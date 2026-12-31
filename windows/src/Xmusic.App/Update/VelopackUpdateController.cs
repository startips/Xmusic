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

    private readonly string _prefsPath;
    private UpdateManager? _activeManager;
    private UpdateInfo? _pendingUpdate;
    private bool _usingFallbackFeed;
    private bool _hasQueuedInstallOnQuit;
    private bool _startupScheduled;

    public event Action? StateChanged;

    public bool IsInstalled { get; private set; }
    public string CurrentVersion { get; private set; }
    public WindowsUpdateChannel CurrentChannel { get; private set; }
    public bool AutoCheckEnabled { get; private set; } = true;
    public bool AutoDownloadOnQuit { get; private set; }

    public bool IsChecking { get; private set; }
    public bool IsDownloading { get; private set; }
    public int DownloadProgressPercent { get; private set; }
    public bool HasAvailableUpdate { get; private set; }
    public string? AvailableVersion { get; private set; }
    public bool IsDownloadedReady { get; private set; }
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

    public VelopackUpdateController()
    {
        string localDir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Xmusic"
        );
        _prefsPath = Path.Combine(localDir, "windows_update_prefs.json");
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

        _ = Task.Run(async () =>
        {
            await Task.Delay(TimeSpan.FromSeconds(4)).ConfigureAwait(false);
            if (!AutoCheckEnabled || HasAvailableUpdate) return;
            await CheckForUpdatesAsync(userInitiated: false).ConfigureAwait(false);
        });
    }

    public void SetChannel(WindowsUpdateChannel channel, bool triggerSilentCheck = true)
    {
        if (CurrentChannel == channel) return;
        CurrentChannel = channel;
        ClearPendingUpdate();
        LastErrorMessage = null;
        SavePrefs();
        RefreshManager();
        NotifyChanged();

        if (triggerSilentCheck && IsInstalled)
        {
            _ = CheckForUpdatesAsync(userInitiated: false);
        }
    }

    public void SetAutoCheckEnabled(bool enabled)
    {
        AutoCheckEnabled = enabled;
        if (!enabled)
        {
            AutoDownloadOnQuit = false;
        }
        SavePrefs();
        NotifyChanged();
    }

    public void SetAutoDownloadOnQuit(bool enabled)
    {
        AutoDownloadOnQuit = enabled && AutoCheckEnabled;
        SavePrefs();
        NotifyChanged();
    }

    public async Task CheckForUpdatesAsync(bool userInitiated)
    {
        if (IsChecking || IsDownloading) return;
        if (!IsInstalled || _activeManager is null)
        {
            if (userInitiated)
            {
                LastErrorMessage = null;
                NotifyChanged();
            }
            return;
        }

        IsChecking = true;
        LastErrorMessage = null;
        NotifyChanged();

        try
        {
            var (mgr, info, usedFallback) = await CheckWithFallbackAsync(userInitiated).ConfigureAwait(false);
            _activeManager = mgr;
            _usingFallbackFeed = usedFallback;
            LastCheckedAt = DateTimeOffset.UtcNow;
            SavePrefs();

            if (info is null)
            {
                ClearPendingUpdate();
            }
            else
            {
                _pendingUpdate = info;
                HasAvailableUpdate = true;
                AvailableVersion = info.TargetFullRelease.Version.ToString();
                IsDownloadedReady = false;
                _hasQueuedInstallOnQuit = false;
            }
        }
        catch (Exception ex)
        {
            if (userInitiated)
            {
                LastErrorMessage = ex.Message;
            }
        }
        finally
        {
            IsChecking = false;
            NotifyChanged();
        }

        if (!userInitiated && HasAvailableUpdate && AutoDownloadOnQuit && _pendingUpdate is not null)
        {
            await DownloadPendingUpdateAsync(applyOnQuit: true).ConfigureAwait(false);
        }
    }

    private async Task<(UpdateManager Manager, UpdateInfo? Info, bool UsedFallback)> CheckWithFallbackAsync(bool userInitiated)
    {
        var primaryMgr = CreateManager(useFallback: false);
        try
        {
            var info = await primaryMgr.CheckForUpdatesAsync().ConfigureAwait(false);
            if (info is not null)
            {
                return (primaryMgr, info, false);
            }
            // On explicit user-initiated checks, verify GitHub directly once in case CDN cached a stale manifest.
            if (userInitiated)
            {
                var fallbackMgr = CreateManager(useFallback: true);
                try
                {
                    var fallbackInfo = await fallbackMgr.CheckForUpdatesAsync().ConfigureAwait(false);
                    if (fallbackInfo is not null)
                    {
                        return (fallbackMgr, fallbackInfo, true);
                    }
                }
                catch
                {
                    // Primary CDN succeeded with up-to-date; ignore fallback probe failure.
                }
            }
            return (primaryMgr, null, false);
        }
        catch
        {
            // Primary CDN unreachable/error -> fall back to direct GitHub Releases.
            var fallbackMgr = CreateManager(useFallback: true);
            var fallbackInfo = await fallbackMgr.CheckForUpdatesAsync().ConfigureAwait(false);
            return (fallbackMgr, fallbackInfo, true);
        }
    }

    public async Task DownloadPendingUpdateAsync(bool applyOnQuit)
    {
        if (IsDownloading || !IsInstalled || _activeManager is null || _pendingUpdate is null) return;

        IsDownloading = true;
        DownloadProgressPercent = 0;
        LastErrorMessage = null;
        NotifyChanged();

        void ReportProgress(int progress)
        {
            int clamped = Math.Clamp(progress, 0, 100);
            if (clamped != DownloadProgressPercent)
            {
                DownloadProgressPercent = clamped;
                NotifyChanged();
            }
        }

        try
        {
            try
            {
                await _activeManager.DownloadUpdatesAsync(_pendingUpdate, ReportProgress).ConfigureAwait(false);
            }
            catch when (!_usingFallbackFeed)
            {
                // CDN download failed or returned invalid payload -> fall back to GitHub Releases cleanly.
                DownloadProgressPercent = 0;
                NotifyChanged();
                var fallbackMgr = CreateManager(useFallback: true);
                var fallbackInfo = await fallbackMgr.CheckForUpdatesAsync().ConfigureAwait(false) ?? _pendingUpdate;
                await fallbackMgr.DownloadUpdatesAsync(fallbackInfo, ReportProgress).ConfigureAwait(false);
                _activeManager = fallbackMgr;
                _pendingUpdate = fallbackInfo;
                _usingFallbackFeed = true;
            }

            DownloadProgressPercent = 100;
            IsDownloadedReady = true;

            if (applyOnQuit && !_hasQueuedInstallOnQuit)
            {
                _activeManager.WaitExitThenApplyUpdates(
                    _pendingUpdate.TargetFullRelease,
                    silent: true,
                    restart: false
                );
                _hasQueuedInstallOnQuit = true;
            }
        }
        catch (Exception ex)
        {
            LastErrorMessage = ex.Message;
        }
        finally
        {
            IsDownloading = false;
            NotifyChanged();
        }
    }

    public void ApplyDownloadedUpdateAndRestart()
    {
        if (!IsInstalled || _activeManager is null || _pendingUpdate is null || !IsDownloadedReady) return;
        _activeManager.ApplyUpdatesAndRestart(_pendingUpdate.TargetFullRelease);
    }

    public void QueueInstallOnQuitIfReady()
    {
        if (_hasQueuedInstallOnQuit || !IsInstalled || _activeManager is null || _pendingUpdate is null || !IsDownloadedReady)
        {
            return;
        }
        _activeManager.WaitExitThenApplyUpdates(
            _pendingUpdate.TargetFullRelease,
            silent: true,
            restart: false
        );
        _hasQueuedInstallOnQuit = true;
    }

    private UpdateManager CreateManager(bool useFallback)
    {
        var source = new SimpleWebSource(useFallback ? FallbackFeedBaseUrl : PrimaryFeedBaseUrl);
        var options = new UpdateOptions
        {
            ExplicitChannel = ChannelFeedId(CurrentChannel),
            AllowVersionDowngrade = false,
        };
        return new UpdateManager(source, options);
    }

    private void RefreshManager()
    {
        try
        {
            var mgr = CreateManager(useFallback: false);
            _activeManager = mgr;
            _usingFallbackFeed = false;
            IsInstalled = mgr.IsInstalled;
            if (mgr.CurrentVersion is { } ver)
            {
                CurrentVersion = ver.ToString();
            }
        }
        catch
        {
            _activeManager = null;
            IsInstalled = false;
        }
    }

    private void ClearPendingUpdate()
    {
        _pendingUpdate = null;
        HasAvailableUpdate = false;
        AvailableVersion = null;
        IsDownloadedReady = false;
        DownloadProgressPercent = 0;
        _hasQueuedInstallOnQuit = false;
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
