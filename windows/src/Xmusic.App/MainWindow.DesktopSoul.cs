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
    private Win32DesktopHost? _desktopHost;
    private DesktopLyricsWindow? _desktopLyrics;
    private nint _hwnd;
    private bool _allowTrueExit;
    private bool _isMiniPlayer;
    private bool _isRestoringWindowBounds;
    private SizeInt32 _savedFullSize = new(1160, 720);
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
            RootGrid.ActualWidth > 0 ? RootGrid.ActualWidth : (_settings.WinWindowWidth ?? 1160),
            RootGrid.ActualHeight > 0 ? RootGrid.ActualHeight : (_settings.WinWindowHeight ?? 720)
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

    // MARK: - Window Geometry Persistence & Responsive Multi-Resolution Adaptation

    private void RestoreSavedWindowBounds()
    {
        bool isUiSmoke = string.Equals(Environment.GetEnvironmentVariable("XMUSIC_UI_SMOKE"), "1", StringComparison.Ordinal);
        _isRestoringWindowBounds = true;
        try
        {
            if (AppWindow.Presenter is OverlappedPresenter op)
            {
                try
                {
                    op.PreferredMinimumWidth = 780;
                    op.PreferredMinimumHeight = 540;
                }
                catch { }
            }

            if (isUiSmoke) return;

            var primaryArea = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary);
            var wa = primaryArea.WorkArea;
            if (wa.Width <= 0 || wa.Height <= 0) return;

            if (_settings.WinWindowWidth is { } savedW && _settings.WinWindowHeight is { } savedH)
            {
                int w = Math.Clamp(savedW, 780, Math.Max(780, wa.Width));
                int h = Math.Clamp(savedH, 540, Math.Max(540, wa.Height));

                int x = wa.X + Math.Max(0, (wa.Width - w) / 2);
                int y = wa.Y + Math.Max(0, (wa.Height - h) / 2);

                if (_settings.WinWindowX is { } savedX && _settings.WinWindowY is { } savedY)
                {
                    var targetArea = DisplayArea.GetFromPoint(
                        new PointInt32(savedX + w / 2, savedY + h / 2),
                        DisplayAreaFallback.Nearest
                    );
                    var twa = targetArea.WorkArea;
                    if (twa.Width > 0 && twa.Height > 0)
                    {
                        w = Math.Clamp(savedW, 780, Math.Max(780, twa.Width));
                        h = Math.Clamp(savedH, 540, Math.Max(540, twa.Height));
                        x = Math.Clamp(savedX, twa.X, twa.X + Math.Max(0, twa.Width - w));
                        y = Math.Clamp(savedY, twa.Y, twa.Y + Math.Max(0, twa.Height - h));
                    }
                }

                AppWindow.MoveAndResize(new RectInt32(x, y, w, h));
                _savedFullSize = new SizeInt32(w, h);
            }

            if (_settings.WinWindowMaximized && AppWindow.Presenter is OverlappedPresenter maxOp)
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
            if (sz.Width < 780 || sz.Height < 540) return;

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
        double w = RootGrid.ActualWidth > 0 ? RootGrid.ActualWidth : 1160;
        if (w < 920) return 172;
        if (w > 1440) return 248;
        return 220;
    }

    private void ApplyResponsiveLayout(double width, double height)
    {
        if (width <= 0 || height <= 0 || _isMiniPlayer) return;

        bool compact = width < 920;
        bool wide = width > 1440;

        SidebarCol.Width = new GridLength(compact ? 188 : (wide ? 244 : 224));
        LeaderboardSidebarCol.Width = new GridLength(compact ? 168 : (wide ? 240 : 210));
        if (_activeLibraryMode == "playlists")
        {
            LibraryPlaylistsCol.Width = new GridLength(GetLibraryPlaylistsColumnWidth());
        }

        // Settings & Listening Stats responsive padding & stacked charts on narrow windows
        var pagePad = compact ? new Thickness(16, 16, 16, 118) : new Thickness(28, 20, 28, 126);
        SettingsContentPanel.Padding = pagePad;
        HistoryStatsContentPanel.Padding = pagePad;
        if (width < 980)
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

        // With vertical volume popover button (32px), full mm:ss / mm:ss fits cleanly down to 920px
        DockTimeText.Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        FloatingDock.MaxWidth = compact ? 780 : (wide ? 1040 : 940);
        FloatingDock.Margin = compact
            ? new Thickness(14, 0, 14, 12)
            : (wide ? new Thickness(28, 0, 28, 16) : new Thickness(24, 0, 24, 14));

        QueueCard.Width = compact ? Math.Clamp(width - 210, 260, 320) : (wide ? 384 : 344);
        CommentsCard.Width = compact ? Math.Clamp(width - 210, 260, 340) : (wide ? 420 : 380);

        NowPlayingContentGrid.Padding = compact
            ? new Thickness(28, 8, 28, 24)
            : (wide ? new Thickness(64, 16, 64, 38) : new Thickness(48, 12, 48, 32));
        double coverSize = Math.Clamp(Math.Min((height - 52) * 0.44, width * 0.27), 170, 346);
        NowPlayingCover.Width = coverSize;
        NowPlayingCover.Height = coverSize;
        NowPlayingLeftCol.Width = Math.Clamp(coverSize + 28, 248, 392);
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
            if (_isMiniPlayer)
            {
                if (_isNowPlayingOpen) OnToggleNowPlayingClick(this, new RoutedEventArgs());
                _savedFullSize = AppWindow.Size;
                MainShellGrid.Visibility = Visibility.Collapsed;
                MiniPlayerShell.Visibility = Visibility.Visible;
                SyncMiniPlayerState();

                if (AppWindow.Presenter is OverlappedPresenter p)
                {
                    p.IsAlwaysOnTop = true;
                    try
                    {
                        p.PreferredMinimumWidth = null;
                        p.PreferredMinimumHeight = null;
                    }
                    catch { }
                }
                AppWindow.Resize(new SizeInt32(390, 146));
            }
            else
            {
                MiniPlayerShell.Visibility = Visibility.Collapsed;
                MainShellGrid.Visibility = Visibility.Visible;

                int w = Math.Max(900, _savedFullSize.Width);
                int h = Math.Max(620, _savedFullSize.Height);
                AppWindow.Resize(new SizeInt32(w, h));
                if (AppWindow.Presenter is OverlappedPresenter p)
                {
                    p.IsAlwaysOnTop = false;
                    try
                    {
                        p.PreferredMinimumWidth = 780;
                        p.PreferredMinimumHeight = 540;
                    }
                    catch { }
                }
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
