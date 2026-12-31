using System.Numerics;
using System.Runtime.InteropServices;
using Microsoft.UI.Composition.SystemBackdrops;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Hosting;
using Microsoft.UI.Xaml.Media;
using Windows.Foundation;
using Xmusic.App.Update;
using Xmusic.App.Visuals;
using Xmusic.Core.Models;

namespace Xmusic.App;

public sealed partial class MainWindow : Window
{
    private readonly VelopackUpdateController _updater = new();
    private bool _isPlaying = true;
    private bool _isNowPlayingOpen;
    private bool _isSyncingUpdateControls;

    public MainWindow()
    {
        InitializeComponent();
        ExtendsContentIntoTitleBar = true;
        TrySetMicaBackdrop();

        Motion.AttachBouncyPress(DockCoverButton, 0.90f);
        Motion.AttachBouncyPress(PlayPauseBtn, 0.86f);
        Motion.AttachBouncyPress(OpenNowPlayingBtn, 0.92f);
        Motion.AttachBouncyPress(ToggleMotionBtn, 0.92f);
        Motion.AttachBouncyPress(CloseNowPlayingBtn, 0.92f);
        Motion.AttachBouncyPress(UpdatePrimaryBtn, 0.92f);
        Motion.AttachBouncyPress(SidebarUpdatePill, 0.92f);

        _updater.StateChanged += () => DispatcherQueue.TryEnqueue(RefreshUpdateUi);
        Closed += (_, _) => _updater.QueueInstallOnQuitIfReady();

        ProbeNativeSdk();
        RefreshMotionTelemetry();
        RefreshUpdateUi();
        _updater.StartBackgroundCheckIfNeeded();
    }

    private void TrySetMicaBackdrop()
    {
        if (MicaController.IsSupported())
        {
            SystemBackdrop = new MicaBackdrop { Kind = MicaKind.BaseAlt };
        }
        else if (DesktopAcrylicController.IsSupported())
        {
            SystemBackdrop = new DesktopAcrylicBackdrop();
        }
    }

    private void ProbeNativeSdk()
    {
        string dllPath = Path.Combine(AppContext.BaseDirectory, "xmusic_sdk_ffi.dll");
        if (File.Exists(dllPath) && NativeLibrary.TryLoad(dllPath, out nint handle))
        {
            NativeLibrary.Free(handle);
            SdkStatusText.Text = "xmusic_sdk_ffi.dll: Loaded successfully (NativeAOT P/Invoke ready)";
        }
        else
        {
            SdkStatusText.Text = "xmusic_sdk_ffi.dll: Not fetched yet (run windows/scripts/fetch_sdk.ps1)";
        }
    }

    private void RefreshMotionTelemetry()
    {
        ToggleMotionBtn.Content = Motion.Style == InterfaceMotion.Lively ? "Motion: Lively" : "Motion: Calm";
        MotionStatusText.Text = $"Motion Style: {Motion.Style} | System Reduce Motion: {Motion.IsReduced} | CoverOpen: {Motion.CoverOpen.PeriodSec * 1000:0}ms / ζ={Motion.CoverOpen.DampingRatio:0.00}";
    }

    private void OnToggleMotionClick(object sender, RoutedEventArgs e)
    {
        Motion.Apply(Motion.Style == InterfaceMotion.Lively ? InterfaceMotion.Calm : InterfaceMotion.Lively);
        RefreshMotionTelemetry();
    }

    private void OnFocusUpdateCardClick(object sender, RoutedEventArgs e)
    {
        if (_isNowPlayingOpen)
        {
            OnToggleNowPlayingClick(sender, e);
        }
        if (!_updater.HasAvailableUpdate)
        {
            _ = _updater.CheckForUpdatesAsync(userInitiated: true);
        }
    }

    private async void OnUpdatePrimaryActionClick(object sender, RoutedEventArgs e)
    {
        if (_updater.IsDownloadedReady)
        {
            _updater.ApplyDownloadedUpdateAndRestart();
            return;
        }
        if (_updater.HasAvailableUpdate)
        {
            await _updater.DownloadPendingUpdateAsync(applyOnQuit: false);
            return;
        }
        await _updater.CheckForUpdatesAsync(userInitiated: true);
    }

    private void OnSelectStableChannelClick(object sender, RoutedEventArgs e)
    {
        _updater.SetChannel(WindowsUpdateChannel.Stable, triggerSilentCheck: true);
    }

    private void OnSelectDevChannelClick(object sender, RoutedEventArgs e)
    {
        _updater.SetChannel(WindowsUpdateChannel.Dev, triggerSilentCheck: true);
    }

    private void OnAutoCheckToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingUpdateControls) return;
        _updater.SetAutoCheckEnabled(AutoCheckToggle.IsOn);
    }

    private void OnAutoDownloadToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingUpdateControls) return;
        _updater.SetAutoDownloadOnQuit(AutoDownloadToggle.IsOn);
    }

    private void RefreshUpdateUi()
    {
        _isSyncingUpdateControls = true;
        try
        {
            bool hasUpdate = _updater.HasAvailableUpdate;
            SettingsUpdateDot.Visibility = hasUpdate ? Visibility.Visible : Visibility.Collapsed;
            UpdateCardDot.Visibility = hasUpdate ? Visibility.Visible : Visibility.Collapsed;
            SidebarUpdatePill.Visibility = hasUpdate ? Visibility.Visible : Visibility.Collapsed;
            if (hasUpdate)
            {
                SidebarUpdatePillText.Text = string.IsNullOrEmpty(_updater.AvailableVersion)
                    ? "New"
                    : $"v{_updater.AvailableVersion}";
            }

            string channelLabel = _updater.CurrentChannel == WindowsUpdateChannel.Dev ? "Dev Preview" : "Stable";
            string checkedText = _updater.LastCheckedAt is { } ts
                ? $" · Checked {ts.ToLocalTime():HH:mm}"
                : string.Empty;
            UpdateVersionSubtitle.Text = $"v{_updater.CurrentVersion} ({channelLabel}){checkedText}";

            if (!_updater.IsInstalled)
            {
                UpdateStatusTitle.Text = "Portable / Local Build (install Setup.exe to enable auto-updates)";
                UpdatePrimaryBtn.Content = "Check for Updates";
                UpdatePrimaryBtn.IsEnabled = false;
            }
            else if (_updater.IsDownloading)
            {
                UpdateStatusTitle.Text = $"Downloading v{_updater.AvailableVersion} ({_updater.DownloadProgressPercent}%)…";
                UpdatePrimaryBtn.Content = $"{_updater.DownloadProgressPercent}%";
                UpdatePrimaryBtn.IsEnabled = false;
            }
            else if (_updater.IsDownloadedReady)
            {
                UpdateStatusTitle.Text = $"v{_updater.AvailableVersion} is ready to install";
                UpdatePrimaryBtn.Content = "Restart to Update";
                UpdatePrimaryBtn.IsEnabled = true;
            }
            else if (_updater.IsChecking)
            {
                UpdateStatusTitle.Text = "Checking for updates…";
                UpdatePrimaryBtn.Content = "Checking…";
                UpdatePrimaryBtn.IsEnabled = false;
            }
            else if (hasUpdate)
            {
                UpdateStatusTitle.Text = $"New version v{_updater.AvailableVersion} available";
                UpdatePrimaryBtn.Content = "Update Now";
                UpdatePrimaryBtn.IsEnabled = true;
            }
            else
            {
                UpdateStatusTitle.Text = "You're up to date";
                UpdatePrimaryBtn.Content = "Check for Updates";
                UpdatePrimaryBtn.IsEnabled = true;
            }

            UpdateProgressBar.Visibility = _updater.IsDownloading ? Visibility.Visible : Visibility.Collapsed;
            UpdateProgressBar.Value = _updater.DownloadProgressPercent;

            bool hasError = !string.IsNullOrWhiteSpace(_updater.LastErrorMessage);
            UpdateErrorText.Visibility = hasError ? Visibility.Visible : Visibility.Collapsed;
            UpdateErrorText.Text = _updater.LastErrorMessage ?? string.Empty;

            var accentStyle = Application.Current.Resources["AccentButtonStyle"] as Style;
            var defaultStyle = Application.Current.Resources["DefaultButtonStyle"] as Style;
            ChannelStableBtn.Style = _updater.CurrentChannel == WindowsUpdateChannel.Stable ? accentStyle : defaultStyle;
            ChannelDevBtn.Style = _updater.CurrentChannel == WindowsUpdateChannel.Dev ? accentStyle : defaultStyle;

            AutoCheckToggle.IsOn = _updater.AutoCheckEnabled;
            AutoCheckToggle.IsEnabled = _updater.IsInstalled;
            AutoDownloadToggle.IsOn = _updater.AutoDownloadOnQuit;
            AutoDownloadToggle.IsEnabled = _updater.IsInstalled && _updater.AutoCheckEnabled;
        }
        finally
        {
            _isSyncingUpdateControls = false;
        }
    }

    private void OnTogglePlayClick(object sender, RoutedEventArgs e)
    {
        _isPlaying = !_isPlaying;
        PlayPauseIcon.Glyph = _isPlaying ? "\uE769" : "\uE768";
        FluidBg.SetState(_isNowPlayingOpen, _isPlaying);
        if (_isNowPlayingOpen)
        {
            Motion.AnimateScale(NowPlayingCover, _isPlaying ? 1.0f : Motion.Scale(0.94f), Motion.Breath);
        }
    }

    private void OnToggleNowPlayingClick(object sender, RoutedEventArgs e)
    {
        _isNowPlayingOpen = !_isNowPlayingOpen;
        NowPlayingOverlay.IsHitTestVisible = _isNowPlayingOpen;
        FluidBg.SetState(_isNowPlayingOpen, _isPlaying);

        // Background fades opacity only (never transform/resize SwapChainPanel)
        Motion.AnimateOpacity(NowPlayingOverlay, _isNowPlayingOpen ? 1f : 0f, durationMs: 220);

        // Compute dock artwork -> Now Playing artwork delta on the compositor thread
        var dockOrigin = DockCoverButton.TransformToVisual(RootGrid).TransformPoint(new Point(0, 0));
        var targetOrigin = NowPlayingCover.TransformToVisual(RootGrid).TransformPoint(new Point(0, 0));

        float dockW = (float)Math.Max(1.0, DockCoverButton.ActualWidth);
        float targetW = (float)Math.Max(1.0, NowPlayingCover.ActualWidth);
        float collapsedScale = dockW / targetW;

        float dx = (float)((dockOrigin.X + dockW * 0.5) - (targetOrigin.X + targetW * 0.5));
        float dy = (float)((dockOrigin.Y + dockW * 0.5) - (targetOrigin.Y + targetW * 0.5));

        ElementCompositionPreview.SetIsTranslationEnabled(NowPlayingCover, true);
        var coverVisual = ElementCompositionPreview.GetElementVisual(NowPlayingCover);
        coverVisual.CenterPoint = new Vector3(targetW * 0.5f, targetW * 0.5f, 0f);

        if (_isNowPlayingOpen)
        {
            // Snap starting point to dock cover, then fly to resting slot with CoverOpen spring
            if (!Motion.IsReduced)
            {
                coverVisual.Scale = new Vector3(collapsedScale, collapsedScale, 1f);
                coverVisual.Properties.InsertVector3("Translation", new Vector3(dx, dy, 0f));
            }
            Motion.AnimateScale(NowPlayingCover, _isPlaying ? 1f : Motion.Scale(0.94f), Motion.CoverOpen);
            Motion.AnimateTranslation(NowPlayingCover, Vector3.Zero, Motion.CoverOpen);

            // Stagger content blocks in behind the cover (70ms + order * 30ms)
            AnimateContentBlock(NowPlayingMeta, show: true, order: 0);
            AnimateContentBlock(NowPlayingLyrics, show: true, order: 1);
        }
        else
        {
            // Exit text quickly (120ms) before cover lands back in dock
            AnimateContentBlock(NowPlayingMeta, show: false, order: 0);
            AnimateContentBlock(NowPlayingLyrics, show: false, order: 1);

            Motion.AnimateScale(NowPlayingCover, collapsedScale, Motion.CoverClose);
            Motion.AnimateTranslation(NowPlayingCover, new Vector3(dx, dy, 0f), Motion.CoverClose);
        }
    }

    private static void AnimateContentBlock(UIElement block, bool show, int order)
    {
        ElementCompositionPreview.SetIsTranslationEnabled(block, true);
        var visual = ElementCompositionPreview.GetElementVisual(block);
        if (show)
        {
            if (!Motion.IsReduced)
            {
                visual.Properties.InsertVector3("Translation", new Vector3(0f, 28f, 0f));
            }
            int delayMs = 70 + order * 30;
            Motion.AnimateOpacity(block, 1f, durationMs: 220, delayMs: delayMs);
            Motion.AnimateTranslation(block, Vector3.Zero, Motion.ContentIn, TimeSpan.FromMilliseconds(delayMs));
        }
        else
        {
            Motion.AnimateOpacity(block, 0f, durationMs: 120);
            Motion.AnimateTranslation(block, new Vector3(0f, 18f, 0f), Motion.CoverClose);
        }
    }
}
