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
    private SizeInt32 _savedFullSize = new(1160, 720);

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
            _desktopHost.PlayPauseRequested += () => DispatcherQueue.TryEnqueue(() => _audio.TogglePlayPause());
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
        }
        catch { }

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
                }
                AppWindow.Resize(new SizeInt32(390, 146));
            }
            else
            {
                MiniPlayerShell.Visibility = Visibility.Collapsed;
                MainShellGrid.Visibility = Visibility.Visible;

                if (AppWindow.Presenter is OverlappedPresenter p)
                {
                    p.IsAlwaysOnTop = false;
                }
                int w = Math.Max(900, _savedFullSize.Width);
                int h = Math.Max(620, _savedFullSize.Height);
                AppWindow.Resize(new SizeInt32(w, h));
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
            case "nav_radio": OnNavPrivateRadioClick(this, new RoutedEventArgs()); break;
            case "nav_favorites": OnNavFavoritesClick(this, new RoutedEventArgs()); break;
            case "nav_history": OnNavHistoryClick(this, new RoutedEventArgs()); break;
            case "nav_local": OnNavLocalMusicClick(this, new RoutedEventArgs()); break;
            case "nav_playlists": OnNavMyPlaylistsClick(this, new RoutedEventArgs()); break;
            case "nav_settings": OnNavSettingsClick(this, new RoutedEventArgs()); break;
            case "play_pause": _audio.TogglePlayPause(); break;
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
