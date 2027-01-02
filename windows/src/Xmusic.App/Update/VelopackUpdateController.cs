using System.Reflection;
using System.Text.Json.Nodes;
using Velopack;
using Velopack.Sources;
using Xmusic.Core.Models;

namespace Xmusic.App.Update;

/// <summary>
/// Manages Velopack app updates for Xmusic Windows with:
/// - Gentle red-dot reminders on background checks (matching Android &amp; macOS Sparkle)
/// - Independent dual channels (`win-x64-stable` / `win-x64-dev`) hosted on fixed `windows-feed` Release
/// - Optional background download + install-on-quit deferral so audio playback is never interrupted
/// - Clean degradation when running unpackaged locally (F5 / portable zip)
/// </summary>
public sealed class VelopackUpdateController
{
    public const string PrimaryFeedBaseUrl = "https://update.444888444.xyz/releases/download/windows-feed/";
    public const string FallbackFeedBaseUrl = "https://github.com/startips/Xmusic/releases/download/windows-feed/";
    public const string StableChannelId = "win-x64-stable";
    public const string DevChannelId = "win-x64-dev";

    private sealed record Release(WindowsUpdateChannel Channel, UpdateManager Manager, UpdateInfo Info,
        bool FromFallback, bool Downloaded = false, bool Automatic = false, bool ApplyOnQuit = true);

    private readonly string _prefsPath;
    private readonly Func<WindowsUpdateChannel, bool, UpdateManager> _createManager;
    private readonly object _gate = new();
    private readonly SemaphoreSlim _downloadGate = new(1, 1);
    private CancellationTokenSource _channelCts = new();
    private volatile Release? _pending;
    private bool _closing;
    private bool _startupScheduled;

    public event Action? StateChanged;
    public event Action<string, string>? LogMessage;

    public bool IsInstalled { get; private set; }
    public string CurrentVersion { get; private set; }
    public WindowsUpdateChannel CurrentChannel { get; private set; }
    public bool AutoCheckEnabled { get; private set; } = true;
    public bool AutoDownloadOnQuit { get; private set; }

    public bool IsChecking { get; private set; }
    public bool IsDownloading { get; private set; }
    public int DownloadProgressPercent { get; private set; }
    public bool HasAvailableUpdate => _pending is not null;
    public string? AvailableVersion => _pending?.Info.TargetFullRelease.Version.ToString();
    public bool IsDownloadedReady => _pending?.Downloaded == true;
    public DateTimeOffset? LastCheckedAt { get; private set; }
    public string? LastErrorMessage { get; private set; }

    public static WindowsUpdateChannel BuildDefaultChannel
    {
        get
        {
            var attrs = typeof(VelopackUpdateController).Assembly.GetCustomAttributes<AssemblyMetadataAttribute>();
            foreach (var attr in attrs)
            {
                if (string.Equals(attr.Key, "XmusicReleaseChannel", StringComparison.Ordinal))
                {
                    return string.Equals(attr.Value, "dev", StringComparison.OrdinalIgnoreCase)
                        ? WindowsUpdateChannel.Dev
                        : WindowsUpdateChannel.Stable;
                }
            }
            return WindowsUpdateChannel.Stable;
        }
    }

    public static string AssemblyDisplayVersion
    {
        get
        {
            var info = typeof(VelopackUpdateController).Assembly
                .GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
            if (!string.IsNullOrWhiteSpace(info))
            {
                int plus = info.IndexOf('+');
                return plus > 0 ? info[..plus] : info;
            }
            return typeof(VelopackUpdateController).Assembly.GetName().Version?.ToString(3) ?? "0.1.0";
        }
    }

    public VelopackUpdateController() : this(Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Xmusic", "windows_update_prefs.json"),
        CreateManager) { }

    internal VelopackUpdateController(string prefsPath, Func<WindowsUpdateChannel, bool, UpdateManager> createManager)
    {
        _prefsPath = prefsPath;
        _createManager = createManager;
        CurrentChannel = BuildDefaultChannel;
        CurrentVersion = AssemblyDisplayVersion;
        LoadPrefs();

        RefreshManager();
    }

    public static string ChannelFeedId(WindowsUpdateChannel channel) =>
        channel == WindowsUpdateChannel.Dev ? DevChannelId : StableChannelId;

    public void StartBackgroundCheckIfNeeded()
    {
        if (_startupScheduled) return;
        _startupScheduled = true;

        if (!IsInstalled || !AutoCheckEnabled) return;
        if (LastCheckedAt is { } last && (DateTimeOffset.UtcNow - last) < TimeSpan.FromMinutes(30))
        {
            return;
        }

        var ct = _channelCts.Token;
        _ = Task.Run(async () =>
        {
            await Task.Delay(TimeSpan.FromSeconds(4)).ConfigureAwait(false);
            if (ct.IsCancellationRequested || !AutoCheckEnabled || HasAvailableUpdate) return;
            await CheckForUpdatesAsync(userInitiated: false).ConfigureAwait(false);
        });
    }

    public void SetChannel(WindowsUpdateChannel channel, bool triggerSilentCheck = true)
    {
        lock (_gate)
        {
            if (_closing || CurrentChannel == channel) return;
            _channelCts.Cancel();
            _channelCts = new CancellationTokenSource();
            CurrentChannel = channel;
            _pending = null;
            IsChecking = IsDownloading = false;
            DownloadProgressPercent = 0;
            LastCheckedAt = null;
            LastErrorMessage = null;
            SavePrefs();
            RefreshManager();
        }
        NotifyChanged();

        if (triggerSilentCheck && IsInstalled)
        {
            _ = CheckForUpdatesAsync(userInitiated: false);
        }
    }

    public void SetAutoCheckEnabled(bool enabled)
    {
        lock (_gate)
        {
            AutoCheckEnabled = enabled;
            if (!enabled) AutoDownloadOnQuit = false;
            SavePrefs();
        }
        NotifyChanged();
    }

    public void SetAutoDownloadOnQuit(bool enabled)
    {
        lock (_gate)
        {
            AutoDownloadOnQuit = enabled && AutoCheckEnabled;
            SavePrefs();
        }
        NotifyChanged();
    }

    public async Task CheckForUpdatesAsync(bool userInitiated)
    {
        CancellationToken ct;
        WindowsUpdateChannel channel;
        lock (_gate)
        {
            if (_closing || IsChecking || IsDownloading || !IsInstalled || IsDownloadedReady) return;
            ct = _channelCts.Token;
            channel = CurrentChannel;
            IsChecking = true;
            LastErrorMessage = null;
        }
        NotifyChanged();
        Release? result = null;
        try
        {
            result = await CheckWithFallbackAsync(channel, userInitiated, ct).ConfigureAwait(false);
            lock (_gate)
            {
                if (ct.IsCancellationRequested) return;
                _pending = result;
                LastCheckedAt = DateTimeOffset.UtcNow;
                SavePrefs();
            }
            LogMessage?.Invoke("INFO", result is not null
                ? $"Update available: v{result.Info.TargetFullRelease.Version} (channel={ChannelFeedId(channel)}, fallback={result.FromFallback})"
                : $"Already up to date (v{CurrentVersion}, channel={ChannelFeedId(channel)})");
        }
        catch (Exception ex)
        {
            LogMessage?.Invoke("WARN", $"Update check failed (channel={ChannelFeedId(channel)}): {ex.Message}");
            lock (_gate) { if (!ct.IsCancellationRequested && userInitiated) LastErrorMessage = ex.Message; }
        }
        finally
        {
            lock (_gate) { if (!ct.IsCancellationRequested) IsChecking = false; }
            if (!ct.IsCancellationRequested) NotifyChanged();
        }

        if (!userInitiated && result is not null) await DownloadAsync(result, automatic: true, applyOnQuit: true).ConfigureAwait(false);
    }

    private async Task<Release?> CheckWithFallbackAsync(WindowsUpdateChannel channel, bool userInitiated, CancellationToken ct)
    {
        var primary = _createManager(channel, false);
        bool primarySucceeded = false;
        try
        {
            var info = await primary.CheckForUpdatesAsync().WaitAsync(ct).ConfigureAwait(false);
            if (info is not null) return new Release(channel, primary, info, false);
            if (!userInitiated) return null;
            primarySucceeded = true;
        }
        catch when (!ct.IsCancellationRequested) { /* Retry against GitHub. */ }

        ct.ThrowIfCancellationRequested();
        try
        {
            var fallback = _createManager(channel, true);
            var info = await fallback.CheckForUpdatesAsync().WaitAsync(ct).ConfigureAwait(false);
            return info is null ? null : new Release(channel, fallback, info, true);
        }
        catch when (primarySucceeded && !ct.IsCancellationRequested) { return null; }
    }

    public Task DownloadPendingUpdateAsync(bool applyOnQuit) => DownloadAsync(_pending, automatic: false, applyOnQuit: applyOnQuit);

    private async Task DownloadAsync(Release? release, bool automatic, bool applyOnQuit)
    {
        CancellationToken ct;
        lock (_gate)
        {
            if (_closing || IsChecking || IsDownloading || !IsInstalled || release is null || release.Downloaded
                || !ReferenceEquals(_pending, release) || (automatic && !AutoDownloadOnQuit)) return;
            ct = _channelCts.Token;
            IsDownloading = true;
            DownloadProgressPercent = 0;
            LastErrorMessage = null;
        }
        NotifyChanged();

        void ReportProgress(int progress)
        {
            int clamped = Math.Clamp(progress, 0, 100);
            lock (_gate)
            {
                if (ct.IsCancellationRequested || !IsDownloading || clamped == DownloadProgressPercent) return;
                DownloadProgressPercent = clamped;
            }
            NotifyChanged();
        }

        // Velopack shares the package directory and update lock between both feeds.
        // Wait for an old download to finish cleanup before starting a new one.
        try
        {
            await _downloadGate.WaitAsync(ct).ConfigureAwait(false);
            try
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    await release.Manager.DownloadUpdatesAsync(release.Info, ReportProgress, ct).ConfigureAwait(false);
                }
                catch when (!release.FromFallback && !ct.IsCancellationRequested)
                {
                    ReportProgress(0);
                    var fallback = _createManager(release.Channel, true);
                    var info = await fallback.CheckForUpdatesAsync().WaitAsync(ct).ConfigureAwait(false) ?? release.Info;
                    ct.ThrowIfCancellationRequested();
                    await fallback.DownloadUpdatesAsync(info, ReportProgress, ct).ConfigureAwait(false);
                    release = new Release(release.Channel, fallback, info, true);
                }
            }
            finally { _downloadGate.Release(); }

            lock (_gate)
            {
                if (ct.IsCancellationRequested) return;
                DownloadProgressPercent = 100;
                _pending = release with { Downloaded = true, Automatic = automatic, ApplyOnQuit = applyOnQuit };
            }
            LogMessage?.Invoke("INFO", $"Downloaded v{release.Info.TargetFullRelease.Version} (auto={automatic}, applyOnQuit={applyOnQuit})");
        }
        catch (Exception ex)
        {
            LogMessage?.Invoke("WARN", $"Update download failed: {ex.Message}");
            lock (_gate) { if (!ct.IsCancellationRequested && !automatic) LastErrorMessage = ex.Message; }
        }
        finally
        {
            lock (_gate) { if (!ct.IsCancellationRequested) IsDownloading = false; }
            if (!ct.IsCancellationRequested) NotifyChanged();
        }
    }

    public void ApplyDownloadedUpdateAndRestart()
    {
        lock (_gate)
        {
            if (_closing || _pending is not { Downloaded: true } ready || ready.Channel != CurrentChannel) return;
            _closing = true;
            _channelCts.Cancel();
            try
            {
                ready.Manager.ApplyUpdatesAndRestart(ready.Info.TargetFullRelease);
            }
            catch (Exception ex)
            {
                _closing = false;
                _channelCts = new CancellationTokenSource();
                LastErrorMessage = ex.Message;
            }
        }
        NotifyChanged();
    }

    public void QueueInstallOnQuitIfReady()
    {
        // Hand off to Update.exe only when actually exiting. An earlier handoff cannot
        // be cancelled if the user changes feeds or disables auto-install later.
        lock (_gate)
        {
            if (_closing) return;
            _closing = true;
            _channelCts.Cancel();
            if (_pending is not { Downloaded: true } ready || ready.Channel != CurrentChannel
                || !ready.ApplyOnQuit || (ready.Automatic && !AutoDownloadOnQuit)) return;
            try { ready.Manager.WaitExitThenApplyUpdates(ready.Info.TargetFullRelease, silent: true, restart: false); }
            catch (Exception ex) { LastErrorMessage = ex.Message; }
        }
    }

    private static UpdateManager CreateManager(WindowsUpdateChannel channel, bool useFallback)
    {
        var source = new SimpleWebSource(useFallback ? FallbackFeedBaseUrl : PrimaryFeedBaseUrl);
        var options = new UpdateOptions
        {
            ExplicitChannel = ChannelFeedId(channel),
            AllowVersionDowngrade = false,
        };
        return new UpdateManager(source, options);
    }

    private void RefreshManager()
    {
        try
        {
            var mgr = _createManager(CurrentChannel, false);
            IsInstalled = mgr.IsInstalled;
            if (mgr.CurrentVersion is { } ver)
            {
                CurrentVersion = ver.ToString();
            }
        }
        catch
        {
            IsInstalled = false;
        }
    }

    private void LoadPrefs()
    {
        try
        {
            if (!File.Exists(_prefsPath)) return;
            var obj = JsonNode.Parse(File.ReadAllText(_prefsPath)) as JsonObject;
            if (obj is null) return;

            if (obj["channel"] is JsonValue chVal && chVal.TryGetValue<string>(out var ch))
            {
                CurrentChannel = string.Equals(ch, "dev", StringComparison.OrdinalIgnoreCase)
                    ? WindowsUpdateChannel.Dev
                    : WindowsUpdateChannel.Stable;
            }
            if (obj["autoCheck"] is JsonValue acVal && acVal.TryGetValue<bool>(out var ac))
            {
                AutoCheckEnabled = ac;
            }
            if (obj["autoDownloadOnQuit"] is JsonValue adVal && adVal.TryGetValue<bool>(out var ad))
            {
                AutoDownloadOnQuit = ad && AutoCheckEnabled;
            }
            if (obj["lastCheckedUtc"] is JsonValue lcVal
                && lcVal.TryGetValue<string>(out var lcStr)
                && DateTimeOffset.TryParse(lcStr, out var dto))
            {
                LastCheckedAt = dto;
            }
        }
        catch
        {
            // Ignore malformed local prefs; fall back to defaults cleanly
        }
    }

    private void SavePrefs()
    {
        try
        {
            string? dir = Path.GetDirectoryName(_prefsPath);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            var obj = new JsonObject
            {
                ["channel"] = CurrentChannel == WindowsUpdateChannel.Dev ? "dev" : "stable",
                ["autoCheck"] = AutoCheckEnabled,
                ["autoDownloadOnQuit"] = AutoDownloadOnQuit,
                ["lastCheckedUtc"] = LastCheckedAt?.ToString("O"),
            };
            File.WriteAllText(_prefsPath, obj.ToJsonString());
        }
        catch
        {
            // Best-effort local preference persistence
        }
    }

    private void NotifyChanged() => StateChanged?.Invoke();
}
