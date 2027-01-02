using System.Collections.ObjectModel;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Windows.Graphics;
using Windows.System;
using WinRT.Interop;
using Xmusic.App.Localization;
using Xmusic.App.Models;
using Xmusic.App.SystemIntegration;
using Xmusic.App.Visuals;

namespace Xmusic.App;

public sealed partial class MainWindow
{
    private const int MinDipWidth = 1060;
    private const int MinDipHeight = 660;
    private const int MiniDipWidth = 390;
    private const int MiniDipHeight = 146;

    private Win32DesktopHost? _desktopHost;
    private DesktopLyricsWindow? _desktopLyrics;
    private nint _hwnd;
    private bool _allowTrueExit;
    private bool _isMiniPlayer;
    private bool _wasMaximizedBeforeMini;
    private bool _isRestoringWindowBounds;
    private SizeInt32 _savedFullSize = new(MinDipWidth, MinDipHeight);
    private readonly DispatcherTimer _windowBoundsSaveTimer = new() { Interval = TimeSpan.FromMilliseconds(500) };

    private readonly ObservableCollection<CommandPaletteItemVm> _commandPaletteRows = [];

    private void InitializeM3DesktopSoul()
    {
        CommandPaletteList.ItemsSource = _commandPaletteRows;
        _hwnd = WindowNative.GetWindowHandle(this);

        try
        {
            string icoPath = Path.Combine(AppContext.BaseDirectory, "Assets", "Xmusic.ico");
            _desktopHost = new Win32DesktopHost(_hwnd, icoPath);
            _desktopHost.RestoreRequested += () => DispatcherQueue.TryEnqueue(RestoreFromTray);
            _desktopHost.PlayPauseRequested += () => DispatcherQueue.TryEnqueue(ToggleOrResumePlayback);
            _desktopHost.PrevRequested += () => DispatcherQueue.TryEnqueue(PlayPrevious);
            _desktopHost.NextRequested += () => DispatcherQueue.TryEnqueue(PlayNextManual);
            _desktopHost.ToggleLyricsRequested += () => DispatcherQueue.TryEnqueue(() => SetDesktopLyricsEnabled(_desktopLyrics is null));
            _desktopHost.ToggleMiniPlayerRequested += () => DispatcherQueue.TryEnqueue(ToggleMiniPlayer);
            _desktopHost.QuitRequested += () => DispatcherQueue.TryEnqueue(() =>
            {
                _allowTrueExit = true;
                Close();
            });
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.InitializeM3DesktopSoul", ex);
        }

        try
        {
            AppWindow.Closing += OnAppWindowClosing;
            AppWindow.Changed += OnAppWindowChanged;
        }
        catch { }

        _windowBoundsSaveTimer.Tick += (_, _) =>
        {
            _windowBoundsSaveTimer.Stop();
            PersistCurrentWindowBounds();
        };

        RootGrid.SizeChanged += (_, e) => ApplyResponsiveLayout(e.NewSize.Width, e.NewSize.Height);
        RestoreSavedWindowBounds();
        ApplyResponsiveLayout(
            RootGrid.ActualWidth > 0 ? RootGrid.ActualWidth : MinDipWidth,
            RootGrid.ActualHeight > 0 ? RootGrid.ActualHeight : MinDipHeight
        );

        _isSyncingSettingsControls = true;
        try
        {
            MinimizeToTrayToggle.IsOn = _settings.WinMinimizeToTrayOnClose;
            DesktopLyricsToggle.IsOn = _settings.DesktopLyricEnabled;
            DesktopLyricsLockToggle.IsOn = _settings.DesktopLyricLocked;
            GlobalHotkeysToggle.IsOn = true;
        }
        finally
        {
            _isSyncingSettingsControls = false;
        }

        if (_settings.DesktopLyricEnabled)
        {
            SetDesktopLyricsEnabled(true);
        }
    }

    private void DisposeM3DesktopSoul()
    {
        try { _windowBoundsSaveTimer.Stop(); } catch { }
        try
        {
            if (_desktopLyrics is not null)
            {
                _desktopLyrics.Close();
                _desktopLyrics = null;
            }
        }
        catch { }
        try { _desktopHost?.Dispose(); } catch { }
    }

    // MARK: - Resizable Window with Fixed Minimum Floor (1060x660 DIP) & Bounds Persistence

    private SizeInt32 ComputeMinPhysicalSize(RectInt32 workArea)
    {
        double scale = Win32DesktopHost.GetDpiScale(_hwnd);
        int targetW = (int)Math.Round(MinDipWidth * scale);
        int targetH = (int)Math.Round(MinDipHeight * scale);

        int maxW = Math.Max(640, workArea.Width - 16);
        int maxH = Math.Max(480, workArea.Height - 16);
        return new SizeInt32(Math.Min(targetW, maxW), Math.Min(targetH, maxH));
    }

    private void ApplyMinWindowConstraints(OverlappedPresenter op, RectInt32 workArea)
    {
        var minSize = ComputeMinPhysicalSize(workArea);
        op.IsResizable = true;
        op.IsMaximizable = true;
        op.IsMinimizable = true;
        try
        {
            op.PreferredMinimumWidth = minSize.Width;
            op.PreferredMinimumHeight = minSize.Height;
        }
        catch { }
    }

    private void RestoreSavedWindowBounds()
    {
        bool isUiSmoke = string.Equals(Environment.GetEnvironmentVariable("XMUSIC_UI_SMOKE"), "1", StringComparison.Ordinal);
        _isRestoringWindowBounds = true;
        try
        {
            var primaryArea = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary);
            var wa = primaryArea.WorkArea;
            if (wa.Width <= 0 || wa.Height <= 0) return;

            var minSize = ComputeMinPhysicalSize(wa);
            if (AppWindow.Presenter is OverlappedPresenter op)
            {
                ApplyMinWindowConstraints(op, wa);
            }

            int w = minSize.Width;
            int h = minSize.Height;
            int x = wa.X + Math.Max(0, (wa.Width - w) / 2);
            int y = wa.Y + Math.Max(0, (wa.Height - h) / 2);

            if (!isUiSmoke && _settings.WinWindowWidth is { } savedW && _settings.WinWindowHeight is { } savedH)
            {
                var targetArea = (_settings.WinWindowX is { } sx && _settings.WinWindowY is { } sy)
                    ? DisplayArea.GetFromPoint(new PointInt32(sx + savedW / 2, sy + savedH / 2), DisplayAreaFallback.Nearest)
                    : primaryArea;
                var twa = targetArea.WorkArea;
                if (twa.Width > 0 && twa.Height > 0)
                {
                    var targetMin = ComputeMinPhysicalSize(twa);
                    if (AppWindow.Presenter is OverlappedPresenter targetOp)
                    {
                        ApplyMinWindowConstraints(targetOp, twa);
                    }
                    w = Math.Clamp(savedW, targetMin.Width, Math.Max(targetMin.Width, twa.Width));
                    h = Math.Clamp(savedH, targetMin.Height, Math.Max(targetMin.Height, twa.Height));
                    x = _settings.WinWindowX is { } savedX
                        ? Math.Clamp(savedX, twa.X, twa.X + Math.Max(0, twa.Width - w))
                        : twa.X + Math.Max(0, (twa.Width - w) / 2);
                    y = _settings.WinWindowY is { } savedY
                        ? Math.Clamp(savedY, twa.Y, twa.Y + Math.Max(0, twa.Height - h))
                        : twa.Y + Math.Max(0, (twa.Height - h) / 2);
                }
            }

            AppWindow.MoveAndResize(new RectInt32(x, y, w, h));
            _savedFullSize = new SizeInt32(w, h);

            if (!isUiSmoke && _settings.WinWindowMaximized && AppWindow.Presenter is OverlappedPresenter maxOp)
            {
                maxOp.Maximize();
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.RestoreSavedWindowBounds", ex);
        }
        finally
        {
            _isRestoringWindowBounds = false;
        }
    }

    private void OnAppWindowChanged(AppWindow sender, AppWindowChangedEventArgs args)
    {
        if (_isRestoringWindowBounds || _isMiniPlayer) return;
        if (args.DidSizeChange || args.DidPositionChange)
        {
            // Keep physical minimum floor synced if moved across monitors with different DPI scaling
            try
            {
                if (AppWindow.Presenter is OverlappedPresenter op && op.State == OverlappedPresenterState.Restored)
                {
                    var area = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary);
                    if (area.WorkArea.Width > 0 && area.WorkArea.Height > 0)
                    {
                        var minSize = ComputeMinPhysicalSize(area.WorkArea);
                        if (op.PreferredMinimumWidth != minSize.Width) op.PreferredMinimumWidth = minSize.Width;
                        if (op.PreferredMinimumHeight != minSize.Height) op.PreferredMinimumHeight = minSize.Height;
                    }
                }
            }
            catch { }

            _windowBoundsSaveTimer.Stop();
            _windowBoundsSaveTimer.Start();
        }
    }

    private void SaveWindowBoundsOnClose()
    {
        _windowBoundsSaveTimer.Stop();
        PersistCurrentWindowBounds();
    }

    private void PersistCurrentWindowBounds()
    {
        bool isUiSmoke = string.Equals(Environment.GetEnvironmentVariable("XMUSIC_UI_SMOKE"), "1", StringComparison.Ordinal);
        if (isUiSmoke || _isMiniPlayer || _storage is null) return;
        try
        {
            if (AppWindow.Presenter is OverlappedPresenter op)
            {
                if (op.State == OverlappedPresenterState.Minimized) return;
                if (op.State == OverlappedPresenterState.Maximized)
                {
                    if (!_settings.WinWindowMaximized)
                    {
                        _settings = _settings with { WinWindowMaximized = true };
                        SaveAppSettings(markSyncDirty: false);
                    }
                    return;
                }
            }

            var sz = AppWindow.Size;
            var pos = AppWindow.Position;
            if (sz.Width < 640 || sz.Height < 480) return;

            _savedFullSize = sz;
            if (_settings.WinWindowWidth == sz.Width
                && _settings.WinWindowHeight == sz.Height
                && _settings.WinWindowX == pos.X
                && _settings.WinWindowY == pos.Y
                && !_settings.WinWindowMaximized)
            {
                return;
            }

            _settings = _settings with
            {
                WinWindowWidth = sz.Width,
                WinWindowHeight = sz.Height,
                WinWindowX = pos.X,
                WinWindowY = pos.Y,
                WinWindowMaximized = false,
            };
            SaveAppSettings(markSyncDirty: false);
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.PersistCurrentWindowBounds", ex);
        }
    }

    private double GetLibraryPlaylistsColumnWidth()
    {
        double w = RootGrid.ActualWidth > 0 ? RootGrid.ActualWidth : MinDipWidth;
        if (w < 940) return 184;
        if (w > 1340) return 244;
        return 212;
    }

    private void ApplyResponsiveLayout(double width, double height)
    {
        if (width <= 0 || height <= 0 || _isMiniPlayer) return;

        bool compact = width < 940;
        bool wide = width > 1340;

        double sidebarW = compact ? 196 : (wide ? 236 : 216);
        SidebarCol.Width = new GridLength(sidebarW);
        LeaderboardSidebarCol.Width = new GridLength(compact ? 176 : (wide ? 236 : 204));
        if (_activeLibraryMode == "playlists")
        {
            LibraryPlaylistsCol.Width = new GridLength(GetLibraryPlaylistsColumnWidth());
        }

        // Compute symmetrical horizontal centering padding instead of MaxWidth on ScrollViewer child
        // (avoids WinUI 3 ScrollContentPresenter horizontal offset shift when ViewportWidth > MaxWidth).
        double stageW = Math.Max(400, width - sidebarW);
        double basePad = compact ? 18 : 24;
        double settingsSidePad = Math.Max(basePad, Math.Floor((stageW - 840) * 0.5));
        double statsSidePad = Math.Max(basePad, Math.Floor((stageW - 940) * 0.5));
        SettingsContentPanel.Padding = new Thickness(settingsSidePad, 18, settingsSidePad, 122);
        HistoryStatsContentPanel.Padding = new Thickness(statsSidePad, 18, statsSidePad, 122);
        if (width < 900)
        {
            StatsTrendCol.Width = new GridLength(1, GridUnitType.Star);
            StatsPeriodCol.Width = new GridLength(0);
            Grid.SetRow(StatsPeriodCard, 1);
            Grid.SetColumn(StatsPeriodCard, 0);
        }
        else
        {
            StatsTrendCol.Width = new GridLength(1.45, GridUnitType.Star);
            StatsPeriodCol.Width = new GridLength(1, GridUnitType.Star);
            Grid.SetRow(StatsPeriodCard, 0);
            Grid.SetColumn(StatsPeriodCard, 1);
        }

        DockTimeText.Visibility = width < 860 ? Visibility.Collapsed : Visibility.Visible;
        FloatingDock.MaxWidth = wide ? 1040 : 940;
        FloatingDock.Margin = compact
            ? new Thickness(16, 0, 16, 12)
            : (wide ? new Thickness(28, 0, 28, 16) : new Thickness(22, 0, 22, 14));

        QueueCard.Width = wide ? 380 : 340;
        CommentsCard.Width = wide ? 416 : 372;

        NowPlayingContentGrid.Padding = compact
            ? new Thickness(28, 8, 28, 22)
            : (wide ? new Thickness(64, 16, 64, 38) : new Thickness(44, 10, 44, 26));
        double coverSize = Math.Clamp(Math.Min((height - 56) * 0.44, width * 0.27), 190, 356);
        NowPlayingCover.Width = coverSize;
        NowPlayingCover.Height = coverSize;
        NowPlayingLeftCol.Width = Math.Clamp(coverSize + 36, 268, 396);
    }

    private void OnAppWindowClosing(AppWindow sender, AppWindowClosingEventArgs args)
    {
        bool isUiSmoke = string.Equals(Environment.GetEnvironmentVariable("XMUSIC_UI_SMOKE"), "1", StringComparison.Ordinal);
        if (!_allowTrueExit && !isUiSmoke && _settings.WinMinimizeToTrayOnClose)
        {
            args.Cancel = true;
            Win32DesktopHost.HideWindow(_hwnd);
            Program.LogInfo("Tray", "Minimized main window to system tray on close");
        }
    }

    private void RestoreFromTray()
    {
        Win32DesktopHost.ShowAndFocusWindow(_hwnd);
    }

    // MARK: - Desktop Lyrics Window

    private void OnToggleDesktopLyricsClick(object sender, RoutedEventArgs e) =>
        SetDesktopLyricsEnabled(_desktopLyrics is null);

    private void OnDesktopLyricsToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        SetDesktopLyricsEnabled(DesktopLyricsToggle.IsOn);
    }

    private void OnDesktopLyricsLockToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        bool locked = DesktopLyricsLockToggle.IsOn;
        _desktopLyrics?.SetLocked(locked);
        _settings = _settings with { DesktopLyricLocked = locked };
        SaveAppSettings(markSyncDirty: false);
    }

    private void OnMinimizeToTrayToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { WinMinimizeToTrayOnClose = MinimizeToTrayToggle.IsOn };
        SaveAppSettings(markSyncDirty: false);
    }

    private void OnGlobalHotkeysToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _desktopHost?.SetGlobalHotkeysEnabled(GlobalHotkeysToggle.IsOn);
    }

    private void SetDesktopLyricsEnabled(bool enabled)
    {
        if (enabled)
        {
            if (_desktopLyrics is null)
            {
                var win = new DesktopLyricsWindow(_settings.DesktopLyricFontSize, _settings.DesktopLyricLocked);
                win.LockChanged += locked => DispatcherQueue.TryEnqueue(() =>
                {
                    _isSyncingSettingsControls = true;
                    DesktopLyricsLockToggle.IsOn = locked;
                    _isSyncingSettingsControls = false;
                    _settings = _settings with { DesktopLyricLocked = locked };
                    SaveAppSettings(markSyncDirty: false);
                });
                win.FontSizeChanged += size =>
                {
                    _settings = _settings with { DesktopLyricFontSize = size };
                    SaveAppSettings(markSyncDirty: false);
                };
                win.CloseRequested += () => DispatcherQueue.TryEnqueue(() => SetDesktopLyricsEnabled(false));
                win.Closed += (_, _) => _desktopLyrics = null;
                win.Activate();
                _desktopLyrics = win;
                UpdateDesktopLyricsCurrentLine();
            }
        }
        else if (_desktopLyrics is not null)
        {
            var old = _desktopLyrics;
            _desktopLyrics = null;
            try { old.Close(); } catch { }
        }

        _isSyncingSettingsControls = true;
        DesktopLyricsToggle.IsOn = _desktopLyrics is not null;
        _isSyncingSettingsControls = false;

        _settings = _settings with { DesktopLyricEnabled = _desktopLyrics is not null };
        SaveAppSettings(markSyncDirty: false);
    }

    private void UpdateDesktopLyricsCurrentLine()
    {
        if (_desktopLyrics is null) return;
        if (_activeLyricIdx >= 0 && _activeLyricIdx < _lyricRows.Count)
        {
            var line = _lyricRows[_activeLyricIdx];
            _desktopLyrics.UpdateLyric(line.Text, _settings.ShowLyricTranslation ? line.Translation : null);
        }
        else if (_currentTrack is not null)
        {
            _desktopLyrics.UpdateLyric($"{_currentTrack.Name} - {_currentTrack.Singer}", null);
        }
    }

    // MARK: - Mini Player Mode

    private void OnToggleMiniPlayerClick(object sender, RoutedEventArgs e) => ToggleMiniPlayer();

    private void ToggleMiniPlayer()
    {
        _isMiniPlayer = !_isMiniPlayer;
        Program.LogInfo("UI", $"MiniPlayer toggled -> {_isMiniPlayer}");

        try
        {
            double scale = Win32DesktopHost.GetDpiScale(_hwnd);
            if (_isMiniPlayer)
            {
                if (_isNowPlayingOpen) OnToggleNowPlayingClick(this, new RoutedEventArgs());
                if (AppWindow.Presenter is OverlappedPresenter p)
                {
                    _wasMaximizedBeforeMini = p.State == OverlappedPresenterState.Maximized;
                    if (_wasMaximizedBeforeMini) p.Restore();
                    else _savedFullSize = AppWindow.Size;
                    p.IsAlwaysOnTop = true;
                    p.IsResizable = false;
                    p.IsMaximizable = false;
                    try
                    {
                        p.PreferredMinimumWidth = null;
                        p.PreferredMinimumHeight = null;
                    }
                    catch { }
                }
                MainShellGrid.Visibility = Visibility.Collapsed;
                MiniPlayerShell.Visibility = Visibility.Visible;
                SyncMiniPlayerState();
                AppWindow.Resize(new SizeInt32(
                    (int)Math.Round(MiniDipWidth * scale),
                    (int)Math.Round(MiniDipHeight * scale)
                ));
            }
            else
            {
                MiniPlayerShell.Visibility = Visibility.Collapsed;
                MainShellGrid.Visibility = Visibility.Visible;

                var area = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary);
                var minSize = ComputeMinPhysicalSize(area.WorkArea);
                int restoreW = Math.Max(minSize.Width, _savedFullSize.Width);
                int restoreH = Math.Max(minSize.Height, _savedFullSize.Height);
                AppWindow.Resize(new SizeInt32(restoreW, restoreH));
                if (AppWindow.Presenter is OverlappedPresenter p)
                {
                    p.IsAlwaysOnTop = false;
                    ApplyMinWindowConstraints(p, area.WorkArea);
                    if (_wasMaximizedBeforeMini) p.Maximize();
                }
                _wasMaximizedBeforeMini = false;
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.ToggleMiniPlayer", ex);
        }
    }

    private void SyncMiniPlayerState()
    {
        MiniTrackTitle.Text = _currentTrack?.Name ?? AppStrings.T("Not Playing", "未在播放");
        MiniTrackArtist.Text = _currentTrack?.Singer ?? AppStrings.T("Select a song to play", "选择歌曲开始播放");
        MiniCoverImage.Source = DockCoverImage.Source;
        MiniPlayPauseIcon.Glyph = _isPlaying ? "\uE769" : "\uE768";
        _desktopHost?.UpdateTrayTooltip(_currentTrack is not null
            ? $"Xmusic · {_currentTrack.Name} - {_currentTrack.Singer}"
            : "Xmusic");
    }

    // MARK: - Ctrl+K Command Palette

    private void OnOpenCommandPaletteClick(object sender, RoutedEventArgs e) => OpenCommandPalette();

    private void OpenCommandPalette()
    {
        CommandPaletteOverlay.Visibility = Visibility.Visible;
        CommandPaletteInput.Text = string.Empty;
        RefreshCommandPaletteItems(string.Empty);
        CommandPaletteInput.Focus(FocusState.Programmatic);
        Motion.AnimateEntranceGate(CommandPaletteCard);
    }

    private void CloseCommandPalette()
    {
        CommandPaletteOverlay.Visibility = Visibility.Collapsed;
    }

    private void OnCommandPaletteBackdropClick(object sender, RoutedEventArgs e) => CloseCommandPalette();

    private void OnCommandPaletteInputChanged(object sender, TextChangedEventArgs e) =>
        RefreshCommandPaletteItems(CommandPaletteInput.Text);

    private void OnCommandPaletteKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == VirtualKey.Escape)
        {
            CloseCommandPalette();
            e.Handled = true;
        }
        else if (e.Key == VirtualKey.Enter && _commandPaletteRows.Count > 0)
        {
            ExecutePaletteCommand(_commandPaletteRows[0].Id);
            e.Handled = true;
        }
    }

    private void OnCommandPaletteItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is CommandPaletteItemVm vm)
        {
            ExecutePaletteCommand(vm.Id);
        }
    }

    private void RefreshCommandPaletteItems(string filter)
    {
        string q = filter.Trim().ToLowerInvariant();
        var all = new List<CommandPaletteItemVm>
        {
            new("nav_search",       AppStrings.T("Go to Search", "前往搜索"), "Ctrl+K"),
            new("nav_songlists",    AppStrings.T("Go to Song Lists", "前往歌单广场"), ""),
            new("nav_leaderboards", AppStrings.T("Go to Leaderboards", "前往排行榜"), ""),
            new("nav_radio",        AppStrings.T("Go to Private Radio", "前往私人电台"), ""),
            new("nav_favorites",    AppStrings.T("Go to Favorites", "前往我喜欢的音乐"), ""),
            new("nav_history",      AppStrings.T("Go to History & Stats", "前往听歌足迹"), ""),
            new("nav_local",        AppStrings.T("Go to Local Music", "前往本地音乐"), ""),
            new("nav_playlists",    AppStrings.T("Go to My Playlists", "前往自建歌单"), ""),
            new("nav_settings",     AppStrings.T("Open Settings", "打开设置"), ""),
            new("play_pause",       AppStrings.T("Play / Pause", "播放 / 暂停"), "Space"),
            new("next_track",       AppStrings.T("Next Track", "下一首"), "Ctrl+Alt+→"),
            new("prev_track",       AppStrings.T("Previous Track", "上一首"), "Ctrl+Alt+←"),
            new("toggle_np",        AppStrings.T("Toggle Immersive Now Playing", "切换沉浸全屏播放页"), ""),
            new("toggle_lyrics",    AppStrings.T("Toggle Desktop Floating Lyrics", "开关桌面悬浮歌词"), "Ctrl+Alt+L"),
            new("toggle_mini",      AppStrings.T("Toggle Mini Player", "切换迷你播放器"), ""),
            new("toggle_theme",     AppStrings.T("Switch Light / Dark Theme", "切换浅色 / 深色主题"), ""),
            new("toggle_lang",      AppStrings.T("Switch Chinese / English", "切换中英文界面"), ""),
        };

        _commandPaletteRows.Clear();
        foreach (var item in all)
        {
            if (q.Length == 0 || item.Title.ToLowerInvariant().Contains(q) || item.Id.Contains(q))
            {
                _commandPaletteRows.Add(item);
            }
        }
    }

    private void ExecutePaletteCommand(string id)
    {
        CloseCommandPalette();
        switch (id)
        {
            case "nav_search": OnNavSearchClick(this, new RoutedEventArgs()); break;
            case "nav_songlists": OnNavSongListsClick(this, new RoutedEventArgs()); break;
            case "nav_leaderboards": OnNavLeaderboardsClick(this, new RoutedEventArgs()); break;
            case "nav_radio": OnNavPrivateRadioClick(this, new RoutedEventArgs()); break;
            case "nav_favorites": OnNavFavoritesClick(this, new RoutedEventArgs()); break;
            case "nav_history": OnNavHistoryClick(this, new RoutedEventArgs()); break;
            case "nav_local": OnNavLocalMusicClick(this, new RoutedEventArgs()); break;
            case "nav_playlists": OnNavMyPlaylistsClick(this, new RoutedEventArgs()); break;
            case "nav_settings": OnNavSettingsClick(this, new RoutedEventArgs()); break;
            case "play_pause": ToggleOrResumePlayback(); break;
            case "next_track": PlayNextManual(); break;
            case "prev_track": PlayPrevious(); break;
            case "toggle_np": OnToggleNowPlayingClick(this, new RoutedEventArgs()); break;
            case "toggle_lyrics": SetDesktopLyricsEnabled(_desktopLyrics is null); break;
            case "toggle_mini": ToggleMiniPlayer(); break;
            case "toggle_theme":
                SetThemeModePreference(RootGrid.ActualTheme == ElementTheme.Dark ? Xmusic.Core.Models.ThemeMode.Light : Xmusic.Core.Models.ThemeMode.Dark);
                break;
            case "toggle_lang":
                SetLanguagePreference(AppStrings.IsChinese ? "en-US" : "zh-CN");
                break;
        }
    }
}
