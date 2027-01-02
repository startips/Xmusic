using System.Collections.ObjectModel;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Media;
using Windows.ApplicationModel.DataTransfer;
using Windows.Storage;
using Windows.UI;
using Xmusic.App.Localization;
using Xmusic.App.Models;
using Xmusic.Core.Models;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Playback;
using Xmusic.Core.Storage;
using Xmusic.Core.Sync;
using Xmusic.Core.Theme;

namespace Xmusic.App;

public sealed partial class MainWindow
{
    private XmusicStorageEngine? _storage;
    private PlaylistRepository? _playlists;
    private ListeningStatsRepository? _stats;
    private SearchHistoryRepository? _searchHistory;
    private XmusicSyncClient? _syncClient;
    private AppSettings _settings = new();
    private AppSettings _settingsBaseline = new();
    private string _activeLibraryListId = PlaylistRepository.ListIdLove;
    private string _activeLibraryMode = "favorites"; // "favorites" | "local" | "playlists"
    private string _activeSettingsTab = "general"; // "general" | "dsp" | "shortcuts" | "sources" | "storage" | "about"
    private string _activeStatsTab = "overview"; // "overview" | "recent"
    private string _activeLogFilter = "all"; // "all" | "error" | "playback" | "other"
    private string _logSearchQuery = string.Empty;
    private int _statsTrendDays = 7; // 7 | 30
    private string? _selectedStatsArtist;
    private string _sidebarPlaylistFilter = string.Empty;
    private string _libraryTrackFilter = string.Empty;
    private string _playlistModalMode = "create"; // "create" | "rename" | "import"
    private string? _playlistModalTargetId;
    private string _importPlaylistSource = "wy";
    private RgbByte _effectiveAccentRgb = new(0x4D, 0xAF, 0x7C);
    private bool _isSyncingSettingsControls;
    private long _lastStatsTickMs;
    private string _lastTopArtistsSig = string.Empty;
    private string _lastTopTracksSig = string.Empty;
    private string _lastRecentTracksSig = string.Empty;

    private readonly ObservableCollection<TrackRowVm> _libraryRows = [];
    private readonly ObservableCollection<StatsTopTrackRowVm> _statsTopTrackRows = [];
    private readonly ObservableCollection<StatsRecentRowVm> _statsRecentRows = [];
    private readonly ObservableCollection<OutputDeviceOptionVm> _outputDeviceOptions = [];
    private readonly ObservableCollection<LogRowVm> _logRows = [];

    private void InitializeM2AStorageAndState()
    {
        LibraryTracksList.ItemsSource = _libraryRows;
        StatsTopTracksList.ItemsSource = _statsTopTrackRows;
        StatsRecentList.ItemsSource = _statsRecentRows;
        OutputDeviceCombo.ItemsSource = _outputDeviceOptions;
        LogsListView.ItemsSource = _logRows;
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetLabeledBy(SyncSourcesToggle, SyncSourcesLabel);

        try
        {
            _storage = new XmusicStorageEngine(Program.AppDataDir);
            _playlists = new PlaylistRepository(_storage);
            _stats = new ListeningStatsRepository(_storage);
            _searchHistory = new SearchHistoryRepository(_storage);
            _userApiPool = new UserApiPoolRepository(_storage);

            string? rawSettings = _storage.GetItem(SettingsCodec.KeySetting);
            _settings = _settingsBaseline = SettingsCodec.ParseSettingsJson(rawSettings);

            var tokenStore = new WindowsDpapiSyncTokenStore(Program.AppDataDir);
            var dispatcher = DispatcherQueue;
            _syncClient = new XmusicSyncClient(
                _storage,
                _playlists,
                _stats,
                tokenStore,
                getSettings: () => _settings,
                applySettings: (_, _) => dispatcher.TryEnqueue(() =>
                {
                    if (_lifetimeCts.IsCancellationRequested || _storage is null) return;
                    _settings = _settingsBaseline = SettingsCodec.ParseSettingsJson(_storage.GetItem(SettingsCodec.KeySetting));
                    ApplyLoadedSettingsToUi();
                }),
                exportUserApis: _userApiPool.ExportSyncPayload,
                applyUserApis: payload =>
                {
                    _userApiPool.ApplyRemotePayload(payload);
                    dispatcher.TryEnqueue(() => _ = RunSourceOperationAsync(LoadAllSavedPoolSourcesAsync));
                }
            );

            _playlists.PlaylistsChanged += () => dispatcher.TryEnqueue(() =>
            {
                RefreshSidebarPlaylists();
                RefreshLibraryView();
                RefreshFavoriteButtonState();
            });
            _stats.StatsChanged += () => dispatcher.TryEnqueue(() => RefreshHistoryStatsView(force: false));
            _searchHistory.HistoryChanged += () => dispatcher.TryEnqueue(RefreshSearchHistoryUi);
            Program.LogsUpdated += () => dispatcher.TryEnqueue(() =>
            {
                if (!_lifetimeCts.IsCancellationRequested
                    && SettingsPage.Visibility == Visibility.Visible
                    && _activeSettingsTab == "storage")
                {
                    RefreshLogsUi();
                }
            });
            _userApiPool.LocalSourcesMutated += () => _syncClient.MarkModuleDirty(SyncModules.UserApis);
            _syncClient.StateChanged += snap => dispatcher.TryEnqueue(() => RefreshSyncUi(snap));

            ApplyLoadedSettingsToUi();
            RefreshSyncUi(_syncClient.Snapshot);
            RestorePlaybackRecoveryIfNeeded();
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.InitializeM2AStorageAndState", ex);
        }
    }

    private void DisposeM2AResources()
    {
        try { _syncClient?.Dispose(); } catch { }
        try { _storage?.Dispose(); } catch { }
    }

    private void SaveAppSettings(bool markSyncDirty = true)
    {
        if (_storage is null) return;
        try
        {
            if (_syncClient is not null)
            {
                _settings = _settingsBaseline = _syncClient.SaveSettings(_settings, markSyncDirty, _settingsBaseline);
            }
            else
            {
                string? raw = _storage.GetItem(SettingsCodec.KeySetting);
                string merged = SettingsCodec.MergeSettingsDeltaJson(raw, _settingsBaseline, _settings);
                _storage.SetItem(SettingsCodec.KeySetting, merged);
                _settings = _settingsBaseline = SettingsCodec.ParseSettingsJson(merged);
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.SaveAppSettings", ex);
        }
    }

    private void ApplyLoadedSettingsToUi()
    {
        _isSyncingSettingsControls = true;
        try
        {
            AppStrings.SetLanguage(_settings.LangId);
            ApplyLocalization();
            ApplyThemeMode(_settings.ThemeMode);
            ApplyThemeSeed(_settings.ThemeSeedId);

            // Audio & Motion preferences
            _playMode = _settings.WinPlayMode;
            UpdatePlayModeIcon();
            ApplyVolumePercent(_settings.WinVolumePercent, persist: false);
            _audio.SetCacheMaxSizeMb(_settings.CacheMaxSizeMb);
            DynamicCoverColorToggle.IsOn = _settings.DynamicCoverColor;
            DynamicBgToggle.IsOn = _settings.DynamicBg;
            FluidBg.Visibility = _settings.DynamicBg ? Visibility.Visible : Visibility.Collapsed;
            LyricTranslationToggle.IsOn = _settings.ShowLyricTranslation;
            SavePlayTimeToggle.IsOn = _settings.SavePlayTime;
            int lyricFont = Math.Clamp(_settings.DesktopLyricFontSize, 14, 32);
            DesktopLyricsFontSlider.Value = lyricFont;
            DesktopLyricsFontValText.Text = $"{lyricFont} pt";
            AutoFailoverToggle.IsOn = _settings.AutoSwitchApiSource;
            AutoSwitchQualityToggle.IsOn = _settings.AutoSwitchQuality;
            SyncSourcesToggle.IsOn = _syncClient?.IsModuleEnabled(SyncModules.UserApis) == true;
            WasapiExclusiveToggle.IsOn = _settings.WinWasapiExclusive;
            _audio.SetOutputConfiguration(_settings.WinOutputDeviceId, _settings.WinWasapiExclusive);
            RefreshPlayQualityButtons();
            RefreshOutputDevicesList();
            int cacheLimit = Math.Clamp(_settings.CacheMaxSizeMb, 256, 4096);
            CacheLimitSlider.Value = cacheLimit;
            CacheLimitValText.Text = $"{cacheLimit} MB";
            RefreshCacheStatsUi();

            DockProgressBar.Effect = _settings.WinProgressEffect;
            NowPlayingProgressBar.Effect = _settings.WinProgressEffect;
            RefreshEffectButtons();

            Visuals.Motion.Apply(_settings.WinInterfaceMotion);
            RefreshMotionTelemetry();

            // EQ & DSP controls
            EqEnabledToggle.IsOn = _settings.EqEnabled;
            int[] bands = _settings.EqBands.Length == 5 ? _settings.EqBands : [0, 0, 0, 0, 0];
            EqBand0Slider.Value = bands[0] / 100.0;
            EqBand1Slider.Value = bands[1] / 100.0;
            EqBand2Slider.Value = bands[2] / 100.0;
            EqBand3Slider.Value = bands[3] / 100.0;
            EqBand4Slider.Value = bands[4] / 100.0;
            BassBoostSlider.Value = _settings.BassBoost;
            LoudnessSlider.Value = _settings.LoudnessGain;
            VolumeNormToggle.IsOn = _settings.VolumeNorm;
            PushDspParametersToAudio();

            RefreshThemeAndLanguageButtons();
            RefreshFavoriteButtonState();
            RefreshSidebarPlaylists();
            RefreshLibraryView();
            RefreshSearchHistoryUi();
            RefreshHistoryStatsView(force: HistoryStatsPage.Visibility == Visibility.Visible);
        }
        finally
        {
            _isSyncingSettingsControls = false;
        }
    }

    private void UpdatePlayModeIcon()
    {
        string glyph = _playMode switch
        {
            PlayMode.Random => "\uE8B1",
            PlayMode.SingleLoop => "\uE8ED",
            PlayMode.ListOrder => "\uE8FD",
            _ => "\uE8EE",
        };
        PlayModeIcon.Glyph = glyph;
        if (NpPlayModeIcon is not null) NpPlayModeIcon.Glyph = glyph;
    }

    private void OnSettingsTabClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string tabId)
        {
            _activeSettingsTab = tabId;
            Visuals.Motion.AnimateJellyPill(btn);
            RefreshSettingsTabStyles();
        }
    }

    private void RefreshSettingsTabStyles()
    {
        SettingsSectionGeneral.Visibility = _activeSettingsTab == "general" ? Visibility.Visible : Visibility.Collapsed;
        SettingsSectionDsp.Visibility = _activeSettingsTab == "dsp" ? Visibility.Visible : Visibility.Collapsed;
        SettingsSectionShortcuts.Visibility = _activeSettingsTab == "shortcuts" ? Visibility.Visible : Visibility.Collapsed;
        SettingsSectionSources.Visibility = _activeSettingsTab == "sources" ? Visibility.Visible : Visibility.Collapsed;
        SettingsSectionStorage.Visibility = _activeSettingsTab == "storage" ? Visibility.Visible : Visibility.Collapsed;
        SettingsSectionAbout.Visibility = _activeSettingsTab == "about" ? Visibility.Visible : Visibility.Collapsed;

        SetPillActive(SettingsTabGeneralBtn, _activeSettingsTab == "general");
        SetPillActive(SettingsTabDspBtn, _activeSettingsTab == "dsp");
        SetPillActive(SettingsTabShortcutsBtn, _activeSettingsTab == "shortcuts");
        SetPillActive(SettingsTabSourcesBtn, _activeSettingsTab == "sources");
        SetPillActive(SettingsTabStorageBtn, _activeSettingsTab == "storage");
        SetPillActive(SettingsTabAboutBtn, _activeSettingsTab == "about");

        if (_activeSettingsTab == "storage")
        {
            RefreshCacheStatsUi();
            RefreshLogsUi();
        }
        else if (_activeSettingsTab == "dsp")
        {
            RefreshOutputDevicesList();
        }
    }

    private void OnDynamicBgToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        bool on = DynamicBgToggle.IsOn;
        _settings = _settings with { DynamicBg = on };
        FluidBg.Visibility = on ? Visibility.Visible : Visibility.Collapsed;
        FluidBg.SetState(_isNowPlayingOpen && on, _isPlaying);
        SaveAppSettings();
    }

    private void OnSavePlayTimeToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { SavePlayTime = SavePlayTimeToggle.IsOn };
        SaveAppSettings();
    }

    private void OnDesktopLyricsFontSizeChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        int size = Math.Clamp((int)Math.Round(e.NewValue), 14, 32);
        if (DesktopLyricsFontValText is not null) DesktopLyricsFontValText.Text = $"{size} pt";
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { DesktopLyricFontSize = size };
        _desktopLyrics?.SetFontSize(size);
        SaveAppSettings(markSyncDirty: false);
    }

    private void OnSelectPlayQualityClick(object sender, RoutedEventArgs e)
    {
        if (sender is not Button btn || btn.Tag is not string quality) return;
        _settings = _settings with { PlayQuality = quality };
        RefreshPlayQualityButtons();
        Program.LogInfo("Audio", $"Preferred streaming quality -> {quality}");
        SaveAppSettings();
    }

    private void RefreshPlayQualityButtons()
    {
        string q = _settings.PlayQuality.ToLowerInvariant();
        SetPillActive(Quality128kBtn, q == "128k");
        SetPillActive(Quality320kBtn, q == "320k");
        SetPillActive(QualityFlacBtn, q == "flac");
        SetPillActive(QualityFlac24Btn, q == "flac24bit");
    }

    private void RefreshOutputDevicesList()
    {
        bool prevGuard = _isSyncingSettingsControls;
        _isSyncingSettingsControls = true;
        try
        {
            _outputDeviceOptions.Clear();
            _outputDeviceOptions.Add(new OutputDeviceOptionVm(string.Empty, AppStrings.T("System Default Output", "跟随系统默认输出设备")));
            var devices = _audio.GetOutputDevices();
            foreach (var dev in devices)
            {
                string label = dev.IsDefault
                    ? $"{dev.FriendlyName} ({AppStrings.T("Default", "默认")})"
                    : dev.FriendlyName;
                _outputDeviceOptions.Add(new OutputDeviceOptionVm(dev.Id, label));
            }

            string targetId = _settings.WinOutputDeviceId ?? string.Empty;
            var match = _outputDeviceOptions.FirstOrDefault(o => string.Equals(o.Id, targetId, StringComparison.Ordinal));
            if (match is null && !string.IsNullOrEmpty(targetId))
            {
                match = new OutputDeviceOptionVm(targetId, AppStrings.T("Saved Device (Unavailable)", "已选设备（当前未连接）"));
                _outputDeviceOptions.Add(match);
            }
            OutputDeviceCombo.SelectedItem = match ?? _outputDeviceOptions[0];
        }
        finally
        {
            _isSyncingSettingsControls = prevGuard;
        }
    }

    private void OnRefreshOutputDevicesClick(object sender, RoutedEventArgs e) => RefreshOutputDevicesList();

    private void OnOutputDeviceSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (_isSyncingSettingsControls || OutputDeviceCombo.SelectedItem is not OutputDeviceOptionVm opt) return;
        string? devId = string.IsNullOrWhiteSpace(opt.Id) ? null : opt.Id;
        _settings = _settings with { WinOutputDeviceId = devId };
        _audio.SetOutputConfiguration(devId, _settings.WinWasapiExclusive);
        Program.LogInfo("Audio", $"Output device selected -> {opt.DisplayName}");
        SaveAppSettings(markSyncDirty: false);
    }

    private void OnCacheLimitSliderChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        int mb = Math.Clamp((int)Math.Round(e.NewValue / 256.0) * 256, 256, 4096);
        if (CacheLimitValText is not null) CacheLimitValText.Text = $"{mb} MB";
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { CacheMaxSizeMb = mb };
        _audio.SetCacheMaxSizeMb(mb);
        SaveAppSettings(markSyncDirty: false);
        RefreshCacheStatsUi();
    }

    private void RefreshCacheStatsUi()
    {
        if (AudioCacheUsedText is null) return;
        var (bytes, files) = _audio.GetAudioCacheStats();
        double mb = bytes / (1024.0 * 1024.0);
        AudioCacheUsedText.Text = AppStrings.T($"{mb:F1} MB ({files} files)", $"{mb:F1} MB（{files} 个音频文件）");
    }

    private void OnClearAudioCacheClick(object sender, RoutedEventArgs e)
    {
        int removed = _audio.ClearAudioCache();
        RefreshCacheStatsUi();
        Program.LogInfo("Storage", $"Cleared audio cache ({removed} file(s) removed)");
        ShowToast(AppStrings.T($"Cleared {removed} cached audio file(s)", $"已清理 {removed} 个音频缓存文件"));
    }

    private void OnClearArtworkCacheClick(object sender, RoutedEventArgs e)
    {
        int removed = 0;
        try
        {
            if (Directory.Exists(ArtworkCacheDir))
            {
                foreach (var f in new DirectoryInfo(ArtworkCacheDir).GetFiles())
                {
                    try { f.Delete(); removed++; } catch { }
                }
            }
        }
        catch (Exception ex)
        {
            Program.LogWarn("Storage", $"Clear artwork cache error: {ex.Message}");
        }
        Program.LogInfo("Storage", $"Cleared artwork cache ({removed} file(s) removed)");
        ShowToast(AppStrings.T($"Cleared {removed} cached cover image(s)", $"已清理 {removed} 个封面缓存文件"));
    }

    private void OnLogsRefreshClick(object sender, RoutedEventArgs e) => RefreshLogsUi();

    private void OnLogsFilterClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string filter)
        {
            _activeLogFilter = filter;
            RefreshLogsUi();
        }
    }

    private void OnLogsSearchChanged(object sender, TextChangedEventArgs e)
    {
        _logSearchQuery = LogsSearchBox.Text.Trim();
        RefreshLogsUi();
    }

    private void RefreshLogsUi()
    {
        if (LogsListView is null || LogsSummaryText is null) return;

        SetPillActive(LogsFilterAllBtn, _activeLogFilter == "all");
        SetPillActive(LogsFilterErrorBtn, _activeLogFilter == "error");
        SetPillActive(LogsFilterPlaybackBtn, _activeLogFilter == "playback");
        SetPillActive(LogsFilterOtherBtn, _activeLogFilter == "other");

        var all = Program.GetRecentLogs();
        IEnumerable<AppLogEntry> filtered = all;
        if (_activeLogFilter == "error")
        {
            filtered = filtered.Where(l => l.Level is "ERROR" or "WARN");
        }
        else if (_activeLogFilter == "playback")
        {
            filtered = filtered.Where(l =>
                l.Category.Contains("Play", StringComparison.OrdinalIgnoreCase)
                || l.Category.Contains("Audio", StringComparison.OrdinalIgnoreCase)
                || l.Category.Contains("UserApi", StringComparison.OrdinalIgnoreCase)
                || l.Category.Contains("Prefetch", StringComparison.OrdinalIgnoreCase)
                || l.Category.Contains("Recovery", StringComparison.OrdinalIgnoreCase)
                || l.Category.Contains("SDK", StringComparison.OrdinalIgnoreCase));
        }
        else if (_activeLogFilter == "other")
        {
            filtered = filtered.Where(l =>
                !l.Category.Contains("Play", StringComparison.OrdinalIgnoreCase)
                && !l.Category.Contains("Audio", StringComparison.OrdinalIgnoreCase)
                && !l.Category.Contains("UserApi", StringComparison.OrdinalIgnoreCase)
                && !l.Category.Contains("Prefetch", StringComparison.OrdinalIgnoreCase));
        }

        if (!string.IsNullOrWhiteSpace(_logSearchQuery))
        {
            string q = _logSearchQuery;
            filtered = filtered.Where(l =>
                l.Category.Contains(q, StringComparison.OrdinalIgnoreCase)
                || l.Message.Contains(q, StringComparison.OrdinalIgnoreCase)
                || l.Level.Contains(q, StringComparison.OrdinalIgnoreCase));
        }

        var list = filtered.Reverse().Take(250).ToList();
        _logRows.Clear();
        foreach (var item in list)
        {
            _logRows.Add(new LogRowVm(item));
        }

        double kb = Program.GetLogFileSizeBytes() / 1024.0;
        LogsSummaryText.Text = AppStrings.T(
            $"{list.Count} / {all.Count} entries · {kb:F1} KB on disk",
            $"显示 {list.Count} / 共 {all.Count} 条 · 磁盘占用 {kb:F1} KB"
        );
    }

    private void OnLogsCopyClick(object sender, RoutedEventArgs e)
    {
        try
        {
            var dp = new DataPackage();
            dp.SetText(Program.ExportFullLogsText());
            Clipboard.SetContent(dp);
            ShowToast(AppStrings.T("Diagnostic logs copied to clipboard", "运行日志已复制到剪贴板"));
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Copy failed: {ex.Message}", $"复制失败：{ex.Message}"));
        }
    }

    private void OnLogsExportClick(object sender, RoutedEventArgs e)
    {
        try
        {
            Directory.CreateDirectory(BackupFolder);
            string file = Path.Combine(BackupFolder, $"xmusic-windows-log-{DateTime.Now:yyyyMMdd-HHmmss}.txt");
            File.WriteAllText(file, Program.ExportFullLogsText());
            ShowToast(AppStrings.T($"Logs exported to Documents\\Xmusic", "日志已导出至 Documents\\Xmusic"), durationSec: 3.5);
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Export failed: {ex.Message}", $"导出失败：{ex.Message}"));
        }
    }

    private void OnLogsOpenFolderClick(object sender, RoutedEventArgs e)
    {
        try
        {
            Directory.CreateDirectory(Program.AppDataDir);
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
            {
                FileName = Program.AppDataDir,
                UseShellExecute = true,
            });
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Failed to open folder: {ex.Message}", $"打开目录失败：{ex.Message}"));
        }
    }

    private void OnLogsClearClick(object sender, RoutedEventArgs e)
    {
        Program.ClearLogs();
        RefreshLogsUi();
        ShowToast(AppStrings.T("Diagnostic logs cleared", "运行日志已清空"));
    }

    private void OnLyricTranslationToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        bool next = LyricTranslationToggle.IsOn;
        _settings = _settings with { ShowLyricTranslation = next };
        foreach (var row in _lyricRows) row.SetShowTranslation(next);
        UpdateDesktopLyricsCurrentLine();
        SaveAppSettings();
    }

    private void OnDynamicCoverColorToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { DynamicCoverColor = DynamicCoverColorToggle.IsOn };
        SaveAppSettings();
        if (_currentTrack is not null)
        {
            _ = UpdateDynamicCoverPaletteAsync(_currentTrack, _lifetimeCts.Token);
        }
        else
        {
            ApplyThemeSeed(_settings.ThemeSeedId);
        }
    }

    // MARK: - Library, Sidebar My Playlists & History Navigation

    private void OnNavFavoritesClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavFavoritesBtn);
        _activeLibraryMode = "favorites";
        _activeLibraryListId = PlaylistRepository.ListIdLove;
        _libraryTrackFilter = string.Empty;
        LibraryFilterBox.Text = string.Empty;
        ShowPage(LibraryPage);
        RefreshLibraryView();
        RefreshSidebarPlaylists();
    }

    private void OnNavLocalMusicClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavLocalMusicBtn);
        _activeLibraryMode = "local";
        _activeLibraryListId = PlaylistRepository.ListIdLocal;
        _libraryTrackFilter = string.Empty;
        LibraryFilterBox.Text = string.Empty;
        ShowPage(LibraryPage);
        RefreshLibraryView();
        RefreshSidebarPlaylists();
    }

    private void OpenFirstOrCreatePlaylist()
    {
        var lists = _playlists?.GetUserPlaylists() ?? Array.Empty<UserPlaylistInfo>();
        if (lists.Count > 0)
        {
            OpenUserPlaylistInStage(lists[0].Id);
        }
        else
        {
            OpenPlaylistModal("create");
        }
    }

    private void OpenUserPlaylistInStage(string playlistId)
    {
        _activeLibraryMode = "playlists";
        _activeLibraryListId = playlistId;
        _libraryTrackFilter = string.Empty;
        LibraryFilterBox.Text = string.Empty;
        ShowPage(LibraryPage);
        RefreshLibraryView();
        RefreshSidebarPlaylists();
    }

    private void OnNavHistoryClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavHistoryBtn);
        ShowPage(HistoryStatsPage);
        RefreshHistoryStatsView(force: true);
    }

    private void OnSidebarPlaylistSearchToggleClick(object sender, RoutedEventArgs e)
    {
        bool show = SidebarPlaylistSearchBox.Visibility != Visibility.Visible;
        SidebarPlaylistSearchBox.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        if (show)
        {
            SidebarPlaylistSearchBox.Focus(FocusState.Programmatic);
        }
        else
        {
            SidebarPlaylistSearchBox.Text = string.Empty;
            _sidebarPlaylistFilter = string.Empty;
            RefreshSidebarPlaylists();
        }
    }

    private void OnSidebarPlaylistSearchChanged(object sender, TextChangedEventArgs e)
    {
        _sidebarPlaylistFilter = SidebarPlaylistSearchBox.Text.Trim();
        RefreshSidebarPlaylists();
    }

    private void RefreshSidebarPlaylists()
    {
        if (_playlists is null || SidebarPlaylistsPanel is null) return;

        var allLists = _playlists.GetUserPlaylists();
        var filtered = string.IsNullOrWhiteSpace(_sidebarPlaylistFilter)
            ? allLists
            : allLists.Where(p => p.Name.Contains(_sidebarPlaylistFilter, StringComparison.OrdinalIgnoreCase)).ToList();

        _navActiveStyle ??= RootGrid.Resources.TryGetValue("SidebarNavActiveBtnStyle", out var a) ? a as Style : null;
        _navIdleStyle ??= RootGrid.Resources.TryGetValue("SidebarNavBtnStyle", out var i) ? i as Style : null;
        bool inPlaylistsPage = LibraryPage.Visibility == Visibility.Visible && _activeLibraryMode == "playlists";

        SidebarPlaylistsPanel.Children.Clear();
        SidebarPlaylistsEmptyText.Visibility = filtered.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        SidebarPlaylistsEmptyText.Text = allLists.Count == 0
            ? AppStrings.T("Click + to create or import", "点击 + 新建或导入歌单")
            : AppStrings.T("No matching playlists", "无匹配歌单");

        int rowIdx = 0;
        foreach (var pl in filtered)
        {
            var captured = pl;
            bool isActive = inPlaylistsPage && string.Equals(_activeLibraryListId, captured.Id, StringComparison.Ordinal);
            var plTracks = _playlists.GetTracks(captured.Id);
            string? coverUrl = plTracks.FirstOrDefault(t => !string.IsNullOrWhiteSpace(t.Img))?.Img;

            var thumbGrid = new Grid();
            thumbGrid.Children.Add(new FontIcon
            {
                Glyph = "\uE93C",
                FontSize = 11,
                Opacity = 0.62,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
            });
            if (!string.IsNullOrWhiteSpace(coverUrl) && Uri.TryCreate(coverUrl, UriKind.Absolute, out var coverUri))
            {
                thumbGrid.Children.Add(new Image
                {
                    Source = new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(coverUri) { DecodePixelWidth = 48 },
                    Stretch = Stretch.UniformToFill,
                });
            }

            var thumbBorder = new Border
            {
                Width = 22,
                Height = 22,
                CornerRadius = new CornerRadius(5),
                Background = ResolveThemeBrush("CoverPlaceholderBrush"),
                Child = thumbGrid,
            };

            var rowGrid = new Grid { ColumnSpacing = 9 };
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            rowGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            Grid.SetColumn(thumbBorder, 0);
            rowGrid.Children.Add(thumbBorder);

            var nameBlock = new TextBlock
            {
                Text = captured.Name,
                FontSize = 13,
                VerticalAlignment = VerticalAlignment.Center,
                TextTrimming = TextTrimming.CharacterEllipsis,
                MaxLines = 1,
            };
            Grid.SetColumn(nameBlock, 1);
            rowGrid.Children.Add(nameBlock);

            var countBlock = new TextBlock
            {
                Text = plTracks.Count.ToString(),
                FontSize = 11,
                Opacity = 0.50,
                VerticalAlignment = VerticalAlignment.Center,
            };
            Grid.SetColumn(countBlock, 2);
            rowGrid.Children.Add(countBlock);

            var flyout = new MenuFlyout();
            var renameItem = new MenuFlyoutItem { Text = AppStrings.T("Rename Playlist", "重命名歌单") };
            renameItem.Click += (_, _) => OpenPlaylistModal("rename", captured.Id, captured.Name);
            flyout.Items.Add(renameItem);
            if (!string.IsNullOrWhiteSpace(captured.Source) && !string.IsNullOrWhiteSpace(captured.SourceListId))
            {
                var refreshItem = new MenuFlyoutItem { Text = AppStrings.T("Refresh Online Tracks", "刷新在线歌单") };
                refreshItem.Click += async (_, _) => await RefreshOnlinePlaylistByIdAsync(captured.Id);
                flyout.Items.Add(refreshItem);
            }
            flyout.Items.Add(new MenuFlyoutSeparator());
            var deleteItem = new MenuFlyoutItem { Text = AppStrings.T("Delete Playlist", "删除歌单") };
            deleteItem.Click += (_, _) => DeleteUserPlaylistById(captured.Id);
            flyout.Items.Add(deleteItem);

            var btn = new Button
            {
                Content = rowGrid,
                Height = 36,
                Padding = new Thickness(10, 0, 10, 0),
                HorizontalContentAlignment = HorizontalAlignment.Stretch,
                Style = isActive ? _navActiveStyle : _navIdleStyle,
                ContextFlyout = flyout,
            };
            if (rowIdx == 0)
            {
                Microsoft.UI.Xaml.Automation.AutomationProperties.SetAutomationId(btn, "SidebarFirstPlaylistBtn");
            }
            rowIdx++;
            btn.Click += (_, _) =>
            {
                Visuals.Motion.AnimateJellyPill(btn);
                OpenUserPlaylistInStage(captured.Id);
            };
            SidebarPlaylistsPanel.Children.Add(btn);
        }
    }

    private void OnLibraryFilterTextChanged(object sender, TextChangedEventArgs e)
    {
        _libraryTrackFilter = LibraryFilterBox.Text.Trim();
        RefreshLibraryView();
    }

    private void RefreshLibraryView()
    {
        if (_playlists is null) return;

        bool isPlaylistsMode = _activeLibraryMode == "playlists";
        bool isLocalMode = _activeLibraryMode == "local";

        LibraryLocalBar.Visibility = isLocalMode ? Visibility.Visible : Visibility.Collapsed;

        UserPlaylistInfo? selectedPlaylist = null;
        if (isPlaylistsMode)
        {
            var lists = _playlists.GetUserPlaylists();
            selectedPlaylist = lists.FirstOrDefault(p => p.Id == _activeLibraryListId) ?? lists.FirstOrDefault();
            if (selectedPlaylist is not null)
            {
                _activeLibraryListId = selectedPlaylist.Id;
                LibraryPageTitle.Text = selectedPlaylist.Name;
                RenamePlaylistBtn.Visibility = Visibility.Visible;
                DeletePlaylistBtn.Visibility = Visibility.Visible;
                bool isOnlineLinked = !string.IsNullOrWhiteSpace(selectedPlaylist.Source) && !string.IsNullOrWhiteSpace(selectedPlaylist.SourceListId);
                LibraryRefreshOnlineBtn.Visibility = isOnlineLinked ? Visibility.Visible : Visibility.Collapsed;
                LibrarySourceBadge.Visibility = isOnlineLinked ? Visibility.Visible : Visibility.Collapsed;
                if (isOnlineLinked)
                {
                    LibrarySourceBadgeText.Text = PlatformSources.DisplayName(selectedPlaylist.Source!, AppStrings.IsChinese);
                }
                LibraryHeroFallbackIcon.Glyph = "\uE93C";
            }
            else
            {
                LibraryPageTitle.Text = AppStrings.T("My Playlists", "我的歌单");
                RenamePlaylistBtn.Visibility = Visibility.Collapsed;
                DeletePlaylistBtn.Visibility = Visibility.Collapsed;
                LibraryRefreshOnlineBtn.Visibility = Visibility.Collapsed;
                LibrarySourceBadge.Visibility = Visibility.Collapsed;
                LibraryHeroFallbackIcon.Glyph = "\uE93C";
            }
        }
        else
        {
            RenamePlaylistBtn.Visibility = Visibility.Collapsed;
            DeletePlaylistBtn.Visibility = Visibility.Collapsed;
            LibraryRefreshOnlineBtn.Visibility = Visibility.Collapsed;
            LibrarySourceBadge.Visibility = Visibility.Collapsed;
            LibraryHeroFallbackIcon.Glyph = isLocalMode ? "\uE8B7" : "\uEB52";
            LibraryPageTitle.Text = isLocalMode
                ? AppStrings.T("Local Music", "本地音乐")
                : AppStrings.T("Favorites", "我喜欢的音乐");
        }

        var allTracks = (isPlaylistsMode && selectedPlaylist is null)
            ? Array.Empty<MusicTrack>()
            : _playlists.GetTracks(_activeLibraryListId);

        string? heroCoverUrl = allTracks.FirstOrDefault(t => !string.IsNullOrWhiteSpace(t.Img))?.Img;
        LibraryHeroCoverImage.Source = (!string.IsNullOrWhiteSpace(heroCoverUrl) && Uri.TryCreate(heroCoverUrl, UriKind.Absolute, out var heroUri))
            ? new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(heroUri) { DecodePixelWidth = 220 }
            : null;

        IEnumerable<MusicTrack> visibleTracks = allTracks;
        if (!string.IsNullOrWhiteSpace(_libraryTrackFilter))
        {
            string q = _libraryTrackFilter;
            visibleTracks = allTracks.Where(t =>
                t.Name.Contains(q, StringComparison.OrdinalIgnoreCase)
                || t.Singer.Contains(q, StringComparison.OrdinalIgnoreCase)
                || t.AlbumName.Contains(q, StringComparison.OrdinalIgnoreCase));
        }

        var list = visibleTracks.ToList();
        _libraryRows.Clear();
        for (int i = 0; i < list.Count; i++)
        {
            _libraryRows.Add(CreateTrackRowVm(i + 1, list[i]));
        }
        LibraryPageSubtitle.Text = string.IsNullOrWhiteSpace(_libraryTrackFilter)
            ? AppStrings.T($"{allTracks.Count} tracks", $"共 {allTracks.Count} 首歌曲")
            : AppStrings.T($"{list.Count} of {allTracks.Count} tracks", $"筛选出 {list.Count} / 共 {allTracks.Count} 首歌曲");
    }

    // MARK: - Create / Rename / Import Online Playlist Modal

    private void OnOpenCreatePlaylistModalClick(object sender, RoutedEventArgs e) =>
        OpenPlaylistModal("create");

    private void OnOpenImportPlaylistModalClick(object sender, RoutedEventArgs e) =>
        OpenPlaylistModal("import");

    private void OnOpenRenamePlaylistModalClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null || _activeLibraryMode != "playlists") return;
        var current = _playlists.GetUserPlaylists().FirstOrDefault(p => p.Id == _activeLibraryListId);
        if (current is not null)
        {
            OpenPlaylistModal("rename", current.Id, current.Name);
        }
    }

    private void OpenPlaylistModal(string mode, string? targetId = null, string? initialText = null)
    {
        _playlistModalMode = mode;
        _playlistModalTargetId = targetId;
        PlaylistModalSpinner.IsActive = false;
        PlaylistModalSpinner.Visibility = Visibility.Collapsed;
        PlaylistModalSubmitBtn.IsEnabled = true;

        bool isImport = mode == "import";
        PlaylistModalSourceRow.Visibility = isImport ? Visibility.Visible : Visibility.Collapsed;
        PlaylistModalHintText.Visibility = isImport ? Visibility.Visible : Visibility.Collapsed;
        RefreshImportPlaylistSourcePills();

        if (mode == "create")
        {
            PlaylistModalTitle.Text = AppStrings.T("New Playlist", "新建歌单");
            PlaylistModalInputBox.PlaceholderText = AppStrings.T("Enter playlist name…", "输入新歌单名称…");
            PlaylistModalSubmitBtn.Content = AppStrings.T("Create", "创建");
        }
        else if (mode == "rename")
        {
            PlaylistModalTitle.Text = AppStrings.T("Rename Playlist", "重命名歌单");
            PlaylistModalInputBox.PlaceholderText = AppStrings.T("Enter new name…", "输入新名称…");
            PlaylistModalSubmitBtn.Content = AppStrings.T("Save", "保存");
        }
        else
        {
            PlaylistModalTitle.Text = AppStrings.T("Import Online Playlist", "导入在线歌单");
            PlaylistModalInputBox.PlaceholderText = AppStrings.T("Paste playlist URL, share link, or ID…", "粘贴歌单链接、分享文案或歌单 ID…");
            PlaylistModalHintText.Text = AppStrings.T(
                "Supports WY / TX / KW / KG / MG share links, URLs, or numeric playlist IDs.",
                "支持小芸 / 小秋 / 小蜗 / 小枸 / 小蜜 歌单链接、分享文本或纯数字 ID。"
            );
            PlaylistModalSubmitBtn.Content = AppStrings.T("Import", "导入");
        }

        PlaylistModalInputBox.Text = initialText ?? string.Empty;
        PlaylistActionOverlay.Visibility = Visibility.Visible;
        PlaylistModalInputBox.Focus(FocusState.Programmatic);
        Visuals.Motion.AnimateEntranceGate(PlaylistActionCard);
    }

    private void ClosePlaylistModal()
    {
        PlaylistActionOverlay.Visibility = Visibility.Collapsed;
    }

    private void OnPlaylistModalCancelClick(object sender, RoutedEventArgs e) => ClosePlaylistModal();

    private void OnImportPlaylistSourceClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string src)
        {
            _importPlaylistSource = src;
            RefreshImportPlaylistSourcePills();
        }
    }

    private void RefreshImportPlaylistSourcePills()
    {
        SetPillActive(ImportSrcWyBtn, _importPlaylistSource == "wy");
        SetPillActive(ImportSrcKwBtn, _importPlaylistSource == "kw");
        SetPillActive(ImportSrcTxBtn, _importPlaylistSource == "tx");
        SetPillActive(ImportSrcKgBtn, _importPlaylistSource == "kg");
        SetPillActive(ImportSrcMgBtn, _importPlaylistSource == "mg");
    }

    private void OnPlaylistModalInputKeyDown(object sender, Microsoft.UI.Xaml.Input.KeyRoutedEventArgs e)
    {
        if (e.Key == Windows.System.VirtualKey.Enter)
        {
            _ = SubmitPlaylistModalAsync();
            e.Handled = true;
        }
        else if (e.Key == Windows.System.VirtualKey.Escape)
        {
            ClosePlaylistModal();
            e.Handled = true;
        }
    }

    private async void OnPlaylistModalSubmitClick(object sender, RoutedEventArgs e) =>
        await SubmitPlaylistModalAsync();

    private async Task SubmitPlaylistModalAsync()
    {
        if (_playlists is null) return;
        string raw = PlaylistModalInputBox.Text.Trim();

        if (_playlistModalMode == "create")
        {
            string name = raw.Length > 0 ? raw : AppStrings.T("New Playlist", "新建歌单");
            var created = _playlists.CreateUserPlaylist(name);
            ClosePlaylistModal();
            OpenUserPlaylistInStage(created.Id);
            ShowToast(AppStrings.T($"Created playlist: {created.Name}", $"已创建歌单：{created.Name}"));
            return;
        }

        if (_playlistModalMode == "rename")
        {
            if (raw.Length == 0 || string.IsNullOrEmpty(_playlistModalTargetId)) return;
            _playlists.RenameUserPlaylist(_playlistModalTargetId, raw);
            ClosePlaylistModal();
            RefreshSidebarPlaylists();
            RefreshLibraryView();
            return;
        }

        // Import online playlist
        var parsed = MusicSdkService.ParsePlaylistImportInput(raw, _importPlaylistSource);
        if (parsed is null)
        {
            ShowToast(AppStrings.T("Invalid playlist link or ID", "无法识别歌单链接或 ID"));
            return;
        }

        PlaylistModalSpinner.IsActive = true;
        PlaylistModalSpinner.Visibility = Visibility.Visible;
        PlaylistModalSubmitBtn.IsEnabled = false;
        try
        {
            var detail = await _sdk.GetSongListDetailAsync(parsed.Value.Source, parsed.Value.ListId, page: 1);
            string name = string.IsNullOrWhiteSpace(detail.Name)
                ? AppStrings.T($"Imported Playlist ({parsed.Value.ListId})", $"导入歌单 ({parsed.Value.ListId})")
                : detail.Name.Trim();
            var created = _playlists.CreateUserPlaylist(name, detail.Tracks, detail.Source, parsed.Value.ListId);
            ClosePlaylistModal();
            OpenUserPlaylistInStage(created.Id);
            ShowToast(AppStrings.T($"Imported '{created.Name}' ({detail.Tracks.Count} tracks)", $"已导入歌单「{created.Name}」（{detail.Tracks.Count} 首）"));
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Import failed: {ex.Message}", $"导入歌单失败：{ex.Message}"), durationSec: 4.2);
        }
        finally
        {
            PlaylistModalSpinner.IsActive = false;
            PlaylistModalSpinner.Visibility = Visibility.Collapsed;
            PlaylistModalSubmitBtn.IsEnabled = true;
        }
    }

    private async void OnRefreshOnlinePlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_activeLibraryMode == "playlists")
        {
            await RefreshOnlinePlaylistByIdAsync(_activeLibraryListId);
        }
    }

    private async Task RefreshOnlinePlaylistByIdAsync(string listId)
    {
        if (_playlists is null) return;
        var pl = _playlists.GetUserPlaylists().FirstOrDefault(p => p.Id == listId);
        if (pl is null || string.IsNullOrWhiteSpace(pl.Source) || string.IsNullOrWhiteSpace(pl.SourceListId)) return;

        try
        {
            var detail = await _sdk.GetSongListDetailAsync(pl.Source, pl.SourceListId, page: 1);
            if (detail.Tracks.Count > 0)
            {
                _playlists.ReplaceUserPlaylistTracks(pl.Id, detail.Tracks);
                ShowToast(AppStrings.T($"Refreshed '{pl.Name}' ({detail.Tracks.Count} tracks)", $"已刷新歌单「{pl.Name}」（{detail.Tracks.Count} 首）"));
            }
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Refresh failed: {ex.Message}", $"刷新歌单失败：{ex.Message}"));
        }
    }

    private void DeleteUserPlaylistById(string listId)
    {
        if (_playlists is null) return;
        if (_playlists.DeleteUserPlaylist(listId))
        {
            if (_activeLibraryMode == "playlists" && _activeLibraryListId == listId)
            {
                var next = _playlists.GetUserPlaylists().FirstOrDefault();
                if (next is not null)
                {
                    _activeLibraryListId = next.Id;
                }
                else
                {
                    _activeLibraryMode = "favorites";
                    _activeLibraryListId = PlaylistRepository.ListIdLove;
                    UpdateActiveSidebarNav(LibraryPage);
                }
            }
            RefreshSidebarPlaylists();
            RefreshLibraryView();
            ShowToast(AppStrings.T("Playlist deleted", "已删除歌单"));
        }
    }

    private static void SetTextIfChanged(TextBlock tb, string value)
    {
        if (!string.Equals(tb.Text, value, StringComparison.Ordinal))
        {
            tb.Text = value;
        }
    }

    private void OnStatsTabClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string tab && tab != _activeStatsTab)
        {
            _activeStatsTab = tab;
            RefreshStatsTabStyles();
            RefreshHistoryStatsView(force: true);
        }
    }

    private void RefreshStatsTabStyles()
    {
        bool isOverview = _activeStatsTab == "overview";
        SetPillActive(StatsTabOverviewBtn, isOverview);
        SetPillActive(StatsTabRecentBtn, !isOverview);
        StatsOverviewPanel.Visibility = isOverview ? Visibility.Visible : Visibility.Collapsed;
        StatsRecentPanel.Visibility = isOverview ? Visibility.Collapsed : Visibility.Visible;
        SetPillActive(StatsTrend7dBtn, _statsTrendDays == 7);
        SetPillActive(StatsTrend30dBtn, _statsTrendDays == 30);
    }

    private void OnStatsTrendRangeClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string tag && int.TryParse(tag, out int days) && days != _statsTrendDays)
        {
            _statsTrendDays = days == 30 ? 30 : 7;
            RefreshStatsTabStyles();
            RefreshHistoryStatsView(force: true);
        }
    }

    private void OnStatsArtistChipClick(object sender, RoutedEventArgs e)
    {
        if (sender is not Button btn) return;
        string? artist = btn.Tag as string;
        if (string.IsNullOrWhiteSpace(artist)) artist = null;
        _selectedStatsArtist = string.Equals(_selectedStatsArtist, artist, StringComparison.OrdinalIgnoreCase)
            ? null
            : artist;
        RefreshHistoryStatsView(force: true);
    }

    private void OnStatsPlayTopTracksClick(object sender, RoutedEventArgs e)
    {
        var tracks = _statsTopTrackRows
            .Select(r => r.Entry.ToMusicTrack())
            .Where(t => t is not null)
            .Cast<MusicTrack>()
            .ToList();
        if (tracks.Count > 0)
        {
            SetQueueAndPlay(tracks, tracks[0]);
        }
    }

    private void OnStatsSyncTopPlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_stats is null || _playlists is null) return;
        string name = string.IsNullOrWhiteSpace(_selectedStatsArtist)
            ? AppStrings.T("My Top 20 Tracks", "最常听 Top 20")
            : AppStrings.T($"{_selectedStatsArtist} · Top Tracks", $"{_selectedStatsArtist} · 常听歌单");
        int count = _stats.SyncTopPlaylist(_playlists, name, _selectedStatsArtist);
        ShowToast(count > 0
            ? AppStrings.T($"Synced {count} tracks to '{name}'", $"已同步 {count} 首歌曲到自建歌单「{name}」")
            : AppStrings.T("No qualified tracks to sync yet", "暂无可同步的常听歌曲"));
    }

    private void OnStatsTopTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is not StatsTopTrackRowVm row) return;
        var track = row.Entry.ToMusicTrack();
        if (track is null) return;
        var all = _statsTopTrackRows
            .Select(r => r.Entry.ToMusicTrack())
            .Where(t => t is not null)
            .Cast<MusicTrack>()
            .ToList();
        SetQueueAndPlay(all.Count > 0 ? all : [track], track);
    }

    private void OnStatsRecentClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is not StatsRecentRowVm row) return;
        var track = row.FallbackTrack ?? _stats?.ResolveRecentTrack(row.Entry);
        if (track is null) return;
        var all = _statsRecentRows
            .Select(r => r.FallbackTrack ?? _stats?.ResolveRecentTrack(r.Entry))
            .Where(t => t is not null)
            .Cast<MusicTrack>()
            .ToList();
        SetQueueAndPlay(all.Count > 0 ? all : [track], track);
    }

    private void RefreshHistoryStatsView(bool force = false)
    {
        if (_stats is null || _playlists is null) return;
        if (!force && HistoryStatsPage.Visibility != Visibility.Visible) return;

        RefreshStatsTabStyles();
        var snap = _stats.GetSnapshot();

        // Keep selected artist valid if data changed via cloud sync
        if (!string.IsNullOrWhiteSpace(_selectedStatsArtist))
        {
            string selKey = ListeningStatsRepository.NormalizeArtistKey(_selectedStatsArtist);
            var matched = snap.TopArtists.FirstOrDefault(a =>
                string.Equals(ListeningStatsRepository.NormalizeArtistKey(a.Singer), selKey, StringComparison.Ordinal));
            _selectedStatsArtist = matched?.Singer;
        }

        // 1. Header Streak Pill + Hero Summary Metrics
        StatsStreakBadge.Visibility = snap.StreakDays > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (snap.StreakDays > 0)
        {
            SetTextIfChanged(StatsStreakBadgeText, AppStrings.T(
                $"🔥 {snap.StreakDays}d streak",
                $"🔥 连续 {snap.StreakDays} 天"
            ));
        }
        SetTextIfChanged(KpiTimeValue, StatsFormatHelper.FormatDuration(snap.TotalSeconds));
        SetTextIfChanged(StatsHeroMetaText, AppStrings.T(
            $"{snap.UniqueTrackCount} unique tracks · {snap.ActiveDaysCount} active days",
            $"累计听过 {snap.UniqueTrackCount} 首不同歌曲 · 活跃 {snap.ActiveDaysCount} 天"
        ));
        SetTextIfChanged(KpiTodayValue, StatsFormatHelper.FormatDuration(snap.TodaySeconds));
        SetTextIfChanged(KpiWeekValue, StatsFormatHelper.FormatDuration(snap.WeekSeconds));
        SetTextIfChanged(KpiPlaysValue, snap.TotalPlays.ToString());
        SetTextIfChanged(KpiStreakValue, AppStrings.T($"{snap.StreakDays} d", $"{snap.StreakDays} 天"));

        // 2. 7D / 30D Trend Chart (Win2D)
        var trendPoints = ListeningStatsRepository.BuildTrendPoints(snap.SafeDailySeconds, _statsTrendDays);
        long peakSec = trendPoints.Count > 0 ? trendPoints.Max(p => p.Seconds) : 0;
        SetTextIfChanged(StatsTrendPeakText, AppStrings.T(
            $"Peak day: {StatsFormatHelper.FormatDuration(peakSec)}",
            $"单日峰值：{StatsFormatHelper.FormatDuration(peakSec)}"
        ));
        bool isLight = RootGrid.ActualTheme == ElementTheme.Light;
        var accentRgb = CoverPaletteCalculator.AdjustForThemeReadability(_effectiveAccentRgb, isLight);
        var accent = Color.FromArgb(255, accentRgb.R, accentRgb.G, accentRgb.B);
        StatsTrendChart.UpdateTrend(trendPoints, accent, isLight);

        // 3. 4-Period Active Hours Distribution (Morning / Afternoon / Evening / Late Night)
        var periods = snap.SafePeriodSeconds;
        long totalPeriodSec = periods[0] + periods[1] + periods[2] + periods[3];
        ProgressBar[] periodBars = [StatsPeriod0Bar, StatsPeriod1Bar, StatsPeriod2Bar, StatsPeriod3Bar];
        TextBlock[] periodVals = [StatsPeriod0Val, StatsPeriod1Val, StatsPeriod2Val, StatsPeriod3Val];
        for (int i = 0; i < 4; i++)
        {
            double pct = totalPeriodSec > 0 ? Math.Round(periods[i] * 100.0 / totalPeriodSec) : 0;
            periodBars[i].Value = pct;
            SetTextIfChanged(periodVals[i], $"{pct:0}% · {StatsFormatHelper.FormatDuration(periods[i])}");
        }

        // 4. Top 16 Artists Interactive Filter Chips
        int langFlag = AppStrings.IsChinese ? 1 : 0;
        string artistSig = string.Join("|", snap.TopArtists.Select(a => $"{a.Singer}:{a.PlayCount}")) + $"#{_selectedStatsArtist}#{langFlag}";
        StatsArtistsCard.Visibility = snap.TopArtists.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        if (force || !string.Equals(artistSig, _lastTopArtistsSig, StringComparison.Ordinal))
        {
            _lastTopArtistsSig = artistSig;
            StatsArtistsChipsPanel.Children.Clear();
            var allBtn = new Button
            {
                Tag = string.Empty,
                Content = AppStrings.T("All Artists", "全部歌手"),
                Padding = new Thickness(12, 5, 12, 5),
                FontSize = 12,
                Style = string.IsNullOrEmpty(_selectedStatsArtist) ? ResolveAccentButtonStyle() : ResolveDefaultButtonStyle(),
            };
            allBtn.Click += OnStatsArtistChipClick;
            StatsArtistsChipsPanel.Children.Add(allBtn);

            foreach (var artist in snap.TopArtists)
            {
                bool active = string.Equals(_selectedStatsArtist, artist.Singer, StringComparison.OrdinalIgnoreCase);
                var chip = new Button
                {
                    Tag = artist.Singer,
                    Content = $"{artist.Singer} ({artist.PlayCount})",
                    Padding = new Thickness(12, 5, 12, 5),
                    FontSize = 12,
                    Style = active ? ResolveAccentButtonStyle() : ResolveDefaultButtonStyle(),
                };
                chip.Click += OnStatsArtistChipClick;
                StatsArtistsChipsPanel.Children.Add(chip);
            }
        }

        // 5. Top 20 Tracks Ranking (filtered by selected artist if any)
        var filteredTop = _stats.GetTopTracksForArtist(_selectedStatsArtist, 20);
        SetTextIfChanged(StatsTopTracksHeader, string.IsNullOrWhiteSpace(_selectedStatsArtist)
            ? AppStrings.T($"Top Tracks ({filteredTop.Count})", $"最常听歌曲 ({filteredTop.Count})")
            : AppStrings.T($"{_selectedStatsArtist} · Top Tracks ({filteredTop.Count})", $"{_selectedStatsArtist} · 常听歌曲 ({filteredTop.Count})"));
        StatsPlayTopBtn.IsEnabled = filteredTop.Count > 0;
        StatsSyncPlaylistBtn.IsEnabled = filteredTop.Count > 0;
        StatsTopTracksEmptyText.Visibility = filteredTop.Count == 0 ? Visibility.Visible : Visibility.Collapsed;

        string topTracksSig = string.Join("|", filteredTop.Select(t => $"{t.Id}:{t.PlayCount}:{t.TotalSeconds / 60}")) + $"#{langFlag}";
        if (force || !string.Equals(topTracksSig, _lastTopTracksSig, StringComparison.Ordinal))
        {
            _lastTopTracksSig = topTracksSig;
            _statsTopTrackRows.Clear();
            for (int i = 0; i < filteredTop.Count; i++)
            {
                _statsTopTrackRows.Add(new StatsTopTrackRowVm(i + 1, filteredTop[i]));
            }
        }

        // 6. Recent Plays Timeline (prefer cross-device synced recentHistory, fallback to local default playlist)
        var syncedRecent = snap.SafeRecentHistory;
        if (syncedRecent.Count > 0)
        {
            string recentSig = "S:" + string.Join("|", syncedRecent.Select(r => $"{r.Id}:{r.PlayedAt}")) + $"#{langFlag}";
            if (force || !string.Equals(recentSig, _lastRecentTracksSig, StringComparison.Ordinal))
            {
                _lastRecentTracksSig = recentSig;
                _statsRecentRows.Clear();
                foreach (var entry in syncedRecent)
                {
                    _statsRecentRows.Add(new StatsRecentRowVm(entry));
                }
            }
        }
        else
        {
            var localRecent = _playlists.GetTracks(PlaylistRepository.ListIdDefault);
            string recentSig = "L:" + string.Join("|", localRecent.Select(t => $"{t.Id}:{t.Name}")) + $"#{langFlag}";
            if (force || !string.Equals(recentSig, _lastRecentTracksSig, StringComparison.Ordinal))
            {
                _lastRecentTracksSig = recentSig;
                _statsRecentRows.Clear();
                foreach (var t in localRecent)
                {
                    var entry = new RecentPlayEntry(t.Id, t.Name, t.Singer, t.Source, t.Img, 0);
                    _statsRecentRows.Add(new StatsRecentRowVm(entry, t));
                }
            }
        }
        StatsRecentEmptyText.Visibility = _statsRecentRows.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
    }

    private void OnLibraryPlayAllClick(object sender, RoutedEventArgs e)
    {
        if (_libraryRows.Count == 0) return;
        var tracks = _libraryRows.Select(r => r.Track).ToList();
        SetQueueAndPlay(tracks, tracks[0]);
    }

    private void OnLibraryTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is TrackRowVm row)
        {
            SetQueueAndPlay(_libraryRows.Select(r => r.Track).ToList(), row.Track);
        }
    }

    private void OnDeleteSelectedPlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_activeLibraryMode == "playlists")
        {
            DeleteUserPlaylistById(_activeLibraryListId);
        }
    }

    private void OnScanLocalFolderClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null) return;
        string path = LocalFolderPathBox.Text.Trim().Trim('"');
        if (string.IsNullOrEmpty(path))
        {
            path = Environment.GetFolderPath(Environment.SpecialFolder.MyMusic);
            LocalFolderPathBox.Text = path;
        }
        int added = _playlists.ImportLocalPaths([path]);
        RefreshLibraryView();
        ShowToast(AppStrings.T($"Imported {added} local tracks", $"已扫描导入 {added} 首本地歌曲"));
    }

    // MARK: - Drag & Drop Local Audio Import

    private void OnRootDragOver(object sender, DragEventArgs e)
    {
        if (e.DataView.Contains(StandardDataFormats.StorageItems))
        {
            e.AcceptedOperation = DataPackageOperation.Copy;
        }
    }

    private async void OnRootDrop(object sender, DragEventArgs e)
    {
        if (_playlists is null || !e.DataView.Contains(StandardDataFormats.StorageItems)) return;
        try
        {
            var items = await e.DataView.GetStorageItemsAsync();
            var paths = items.Select(i => i.Path).Where(p => !string.IsNullOrWhiteSpace(p)).ToList();
            int added = _playlists.ImportLocalPaths(paths);
            if (added > 0)
            {
                _activeLibraryMode = "local";
                _activeLibraryListId = PlaylistRepository.ListIdLocal;
                ShowPage(LibraryPage);
                RefreshLibraryView();
                ShowToast(AppStrings.T($"Imported {added} audio files", $"已拖入 {added} 首本地歌曲"));
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.OnRootDrop", ex);
        }
    }

    // MARK: - Favorites Heart Toggle

    private void OnToggleFavoriteClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null || _currentTrack is null)
        {
            ShowToast(AppStrings.T("Play a track first to favorite it", "请先播放歌曲再收藏"));
            return;
        }
        bool fav = _playlists.ToggleFavorite(_currentTrack);
        RefreshFavoriteButtonState();
        SyncAllTrackRowStates();
        if (fav)
        {
            Visuals.Motion.AnimateLikeBurst(DockFavoriteBtn);
        }
    }

    private void RefreshFavoriteButtonState()
    {
        bool isFav = _currentTrack is not null && (_playlists?.IsFavorite(_currentTrack.Id) ?? false);
        string glyph = isFav ? "\uEB52" : "\uEB51"; // HeartFill vs Heart
        var red = new SolidColorBrush(Color.FromArgb(255, 0xE5, 0x48, 0x4D));
        DockFavoriteIcon.Glyph = glyph;
        if (isFav) DockFavoriteIcon.Foreground = red;
        else DockFavoriteIcon.ClearValue(IconElement.ForegroundProperty);
        NpFavoriteIcon.Glyph = glyph;
        NpFavoriteIcon.Foreground = isFav ? red : new SolidColorBrush(Color.FromArgb(255, 255, 255, 255));
    }

    // MARK: - Runtime Language, Theme Mode & 6 Brand Theme Seeds

    private void OnSelectLangZh(object sender, RoutedEventArgs e) => SetLanguagePreference("zh-CN");
    private void OnSelectLangEn(object sender, RoutedEventArgs e) => SetLanguagePreference("en-US");

    private void SetLanguagePreference(string langId)
    {
        _settings = _settings with { LangId = langId };
        AppStrings.SetLanguage(langId);
        ApplyLocalization();
        RefreshThemeAndLanguageButtons();
        SaveAppSettings();
    }

    private void OnSelectThemeSystem(object sender, RoutedEventArgs e) => SetThemeModePreference(ThemeMode.System);
    private void OnSelectThemeLight(object sender, RoutedEventArgs e) => SetThemeModePreference(ThemeMode.Light);
    private void OnSelectThemeDark(object sender, RoutedEventArgs e) => SetThemeModePreference(ThemeMode.Dark);

    private void SetThemeModePreference(ThemeMode mode)
    {
        _settings = _settings with { ThemeMode = mode };
        ApplyThemeMode(mode);
        RefreshThemeAndLanguageButtons();
        SaveAppSettings();
    }

    private void ApplyThemeMode(ThemeMode mode)
    {
        RootGrid.RequestedTheme = mode switch
        {
            ThemeMode.Light => ElementTheme.Light,
            ThemeMode.Dark => ElementTheme.Dark,
            _ => ElementTheme.Default,
        };
        ApplyThemeAwareProgressColors();
        UpdateTitleBarCaptionColors(_isNowPlayingOpen || RootGrid.ActualTheme == ElementTheme.Dark);
        ApplyThemeSeed(_settings.ThemeSeedId);
    }

    private void OnSelectThemeSeedClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string seedId)
        {
            _settings = _settings with { ThemeSeedId = seedId };
            ApplyThemeSeed(seedId);
            SaveAppSettings();
        }
    }

    private SolidColorBrush? ResolveThemeBrush(string key)
    {
        if (Application.Current.Resources is not ResourceDictionary res) return null;
        string dictKey = RootGrid.ActualTheme == ElementTheme.Light ? "Light" : "Default";
        if (res.ThemeDictionaries.TryGetValue(dictKey, out var obj)
            && obj is ResourceDictionary dict
            && dict.TryGetValue(key, out var val)
            && val is SolidColorBrush sb)
        {
            return sb;
        }
        return null;
    }

    private void ApplyEffectiveAccentColor(RgbByte rawAccent)
    {
        _effectiveAccentRgb = rawAccent;
        var lightRgb = CoverPaletteCalculator.AdjustForThemeReadability(rawAccent, isLightTheme: true);
        var darkRgb = CoverPaletteCalculator.AdjustForThemeReadability(rawAccent, isLightTheme: false);

        var lightPrimary = Color.FromArgb(255, lightRgb.R, lightRgb.G, lightRgb.B);
        var lightSecondary = Color.FromArgb(255, (byte)Math.Min(255, lightRgb.R + 18), (byte)Math.Min(255, lightRgb.G + 18), (byte)Math.Min(255, lightRgb.B + 18));
        var lightTertiary = Color.FromArgb(255, (byte)(lightRgb.R * 0.84), (byte)(lightRgb.G * 0.84), (byte)(lightRgb.B * 0.84));
        var navPillLight = Color.FromArgb(0x22, lightRgb.R, lightRgb.G, lightRgb.B);
        var coverLight = Color.FromArgb(0x1E, lightRgb.R, lightRgb.G, lightRgb.B);
        var badgeLight = Color.FromArgb(0x22, lightRgb.R, lightRgb.G, lightRgb.B);

        var darkPrimary = Color.FromArgb(255, darkRgb.R, darkRgb.G, darkRgb.B);
        var darkSecondary = Color.FromArgb(255, (byte)Math.Min(255, darkRgb.R + 20), (byte)Math.Min(255, darkRgb.G + 20), (byte)Math.Min(255, darkRgb.B + 20));
        var darkTertiary = Color.FromArgb(255, (byte)(darkRgb.R * 0.82), (byte)(darkRgb.G * 0.82), (byte)(darkRgb.B * 0.82));
        var navPillDark = Color.FromArgb(0x2E, darkRgb.R, darkRgb.G, darkRgb.B);
        var coverDark = Color.FromArgb(0x24, darkRgb.R, darkRgb.G, darkRgb.B);
        var badgeDark = Color.FromArgb(0x28, darkRgb.R, darkRgb.G, darkRgb.B);

        static void SetBrushColor(ResourceDictionary d, string key, Color c)
        {
            if (d.TryGetValue(key, out var existing) && existing is SolidColorBrush sb)
            {
                sb.Color = c;
            }
            else
            {
                d[key] = new SolidColorBrush(c);
            }
        }

        if (Application.Current.Resources is ResourceDictionary res)
        {
            void UpdateDict(
                ResourceDictionary d,
                Color primary,
                Color secondary,
                Color tertiary,
                Color navPill,
                Color coverBg,
                Color badgeBg)
            {
                SetBrushColor(d, "XmusicAccentBrush", primary);
                SetBrushColor(d, "XmusicAccentSecondaryBrush", secondary);
                SetBrushColor(d, "XmusicAccentTertiaryBrush", tertiary);
                SetBrushColor(d, "AccentFillColorDefaultBrush", primary);
                SetBrushColor(d, "AccentFillColorSecondaryBrush", secondary);
                SetBrushColor(d, "AccentFillColorTertiaryBrush", tertiary);
                SetBrushColor(d, "SliderTrackValueFill", primary);
                SetBrushColor(d, "SliderTrackValueFillPointerOver", secondary);
                SetBrushColor(d, "SliderTrackValueFillPressed", tertiary);
                SetBrushColor(d, "SliderThumbBackground", primary);
                SetBrushColor(d, "SliderThumbBackgroundPointerOver", secondary);
                SetBrushColor(d, "SliderThumbBackgroundPressed", tertiary);
                SetBrushColor(d, "ToggleSwitchFillOn", primary);
                SetBrushColor(d, "ToggleSwitchFillOnPointerOver", secondary);
                SetBrushColor(d, "ToggleSwitchFillOnPressed", tertiary);
                SetBrushColor(d, "NavActivePillBrush", navPill);
                SetBrushColor(d, "CoverPlaceholderBrush", coverBg);
                SetBrushColor(d, "BadgeAccentBgBrush", badgeBg);
            }

            if (res.ThemeDictionaries.TryGetValue("Light", out var lightObj) && lightObj is ResourceDictionary lightDict)
            {
                UpdateDict(lightDict, lightPrimary, lightSecondary, lightTertiary, navPillLight, coverLight, badgeLight);
            }
            if (res.ThemeDictionaries.TryGetValue("Default", out var darkObj) && darkObj is ResourceDictionary darkDict)
            {
                UpdateDict(darkDict, darkPrimary, darkSecondary, darkTertiary, navPillDark, coverDark, badgeDark);
            }
        }

        PushDspParametersToAudio();
        if (HistoryStatsPage.Visibility == Visibility.Visible)
        {
            RefreshHistoryStatsView(force: true);
        }
        if (PrivateRadioPage.Visibility == Visibility.Visible)
        {
            RefreshRadioChannelUi();
        }
    }

    private void ApplyThemeSeed(string seedId)
    {
        var seed = XmusicThemeSeeds.Find(seedId);

        // Highlight active theme seed swatch ring in Settings
        (Button Btn, string Id)[] swatches =
        [
            (SeedXmusicBtn, "xmusic"),
            (SeedOceanBtn, "ocean"),
            (SeedIrisBtn, "iris"),
            (SeedCoralBtn, "coral"),
            (SeedAmberBtn, "amber"),
            (SeedSlateBtn, "slate"),
        ];
        foreach (var (swBtn, id) in swatches)
        {
            if (swBtn is null) continue;
            bool active = string.Equals(seed.Id, id, StringComparison.OrdinalIgnoreCase);
            swBtn.Background = active
                ? new SolidColorBrush(Color.FromArgb(0x30, seed.R, seed.G, seed.B))
                : new SolidColorBrush(Color.FromArgb(0, 0, 0, 0));
        }

        if (_settings.DynamicCoverColor && _activeCoverPalette is { } cp)
        {
            ApplyCoverOrSeedAtmosphere(cp);
        }
        else
        {
            var seedRgb = new RgbByte(seed.R, seed.G, seed.B);
            ApplyCoverOrSeedAtmosphere(CoverPaletteCalculator.FromSeed(seedRgb), overrideAccent: seedRgb);
        }
    }

    private void RefreshThemeAndLanguageButtons()
    {
        SetPillActive(LangZhBtn, AppStrings.IsChinese);
        SetPillActive(LangEnBtn, !AppStrings.IsChinese);
        SetPillActive(ThemeSystemBtn, _settings.ThemeMode == ThemeMode.System);
        SetPillActive(ThemeLightBtn, _settings.ThemeMode == ThemeMode.Light);
        SetPillActive(ThemeDarkBtn, _settings.ThemeMode == ThemeMode.Dark);
    }

    private void ApplyLocalization()
    {
        bool zh = AppStrings.IsChinese;

        // Sidebar & navigation
        SectionDiscoverLabel.Text = AppStrings.T("DISCOVER", "发现音乐");
        SectionLibraryLabel.Text = AppStrings.T("LIBRARY", "我的曲库");
        SectionPlaylistsLabel.Text = AppStrings.T("MY PLAYLISTS", "我的歌单");
        NavSearchLabel.Text = AppStrings.T("Search", "搜索");
        NavSongListsLabel.Text = AppStrings.T("Song Lists", "歌单广场");
        NavLeaderboardsLabel.Text = AppStrings.T("Leaderboards", "排行榜");
        NavPrivateRadioLabel.Text = AppStrings.T("Private Radio", "私人电台");
        NavFavoritesLabel.Text = AppStrings.T("Favorites", "我喜欢的音乐");
        NavHistoryLabel.Text = AppStrings.T("History & Stats", "听歌足迹");
        NavLocalMusicLabel.Text = AppStrings.T("Local Music", "本地音乐");
        NavSettingsLabel.Text = AppStrings.T("Settings", "设置");
        SidebarMenuNewPlaylistItem.Text = AppStrings.T("New Playlist", "新建歌单");
        SidebarMenuImportPlaylistItem.Text = AppStrings.T("Import Online Playlist", "导入在线歌单");
        SidebarPlaylistSearchBox.PlaceholderText = AppStrings.T("Filter playlists…", "搜索我的歌单…");

        // Search page (Songs + Song Lists + 6 platform labels + History & Hot Search + Table Headers)
        SearchSubmitBtn.Content = AppStrings.T("Search", "搜索");
        SearchTypeSongsBtn.Content = AppStrings.T("Songs", "单曲");
        SearchTypeListsBtn.Content = AppStrings.T("Song Lists", "歌单");
        SearchSrcAllBtn.Content = PlatformSources.DisplayName("all", zh);
        SearchSrcWyBtn.Content = PlatformSources.DisplayName("wy", zh);
        SearchSrcKwBtn.Content = PlatformSources.DisplayName("kw", zh);
        SearchSrcTxBtn.Content = PlatformSources.DisplayName("tx", zh);
        SearchSrcKgBtn.Content = PlatformSources.DisplayName("kg", zh);
        SearchSrcMgBtn.Content = PlatformSources.DisplayName("mg", zh);
        SearchHistoryHeader.Text = AppStrings.T("Recent Searches", "搜索历史");
        SearchHistoryClearBtn.Content = AppStrings.T("Clear", "清空");
        UpdateHotSearchHeaderText();
        SearchColTitleLabel.Text = AppStrings.T("Title", "歌曲");
        SearchColArtistLabel.Text = AppStrings.T("Artist", "歌手");
        SearchColAlbumLabel.Text = AppStrings.T("Album", "专辑");
        SearchColTimeLabel.Text = AppStrings.T("Time", "时长");
        UpdateSearchPlaceholderAndVisibility();
        RefreshSearchStatusBanner();

        // Song Lists page
        SongListBackBtn.Content = AppStrings.T("← Back", "← 返回");
        SongListPlayAllBtn.Content = AppStrings.T("Play All", "播放全部");
        SongListImportLocalBtn.Content = AppStrings.T("Save to My Playlists", "收藏到我的歌单");
        SlSrcWyBtn.Content = zh ? "小芸" : "WY";
        SlSrcKwBtn.Content = zh ? "小蜗" : "KW";
        SlSrcTxBtn.Content = zh ? "小秋" : "TX";
        SlSrcKgBtn.Content = zh ? "小枸" : "KG";
        SlSrcMgBtn.Content = zh ? "小蜜" : "MG";
        SlSortHotBtn.Content = AppStrings.T("Hot", "最热");
        SlSortNewBtn.Content = AppStrings.T("New", "最新");
        SongListAllTagsBtn.Content = AppStrings.T("Categories", "全部分类");
        UpdateSongListsHeaderText();
        if (_songListTagsCache.TryGetValue(_songListSource, out var cachedTags))
        {
            RebuildSongListTagPills(cachedTags.Hot, cachedTags.Groups);
        }

        // Leaderboards page
        LeaderboardsPageTitle.Text = AppStrings.T("Leaderboards", "排行榜");
        LeaderboardPlayAllBtn.Content = AppStrings.T("Play All", "播放榜单");
        if (_leaderboardRows.Count == 0)
        {
            LeaderboardActiveTitleText.Text = AppStrings.T("Top Chart", "精选榜单");
        }
        LbSrcWyBtn.Content = zh ? "小芸" : "WY";
        LbSrcKwBtn.Content = zh ? "小蜗" : "KW";
        LbSrcTxBtn.Content = zh ? "小秋" : "TX";
        LbSrcKgBtn.Content = zh ? "小枸" : "KG";
        LbSrcMgBtn.Content = zh ? "小蜜" : "MG";

        // Private Radio page (Channel Cards)
        RadioPageTitle.Text = AppStrings.T("Private Radio", "私人电台");
        RadioPageSubtitle.Text = AppStrings.T(
            "Pick a channel and let Xmusic curate an endless stream tuned to your taste.",
            "选择任意电台频道，由本地口味画像为你持续推送合拍好歌。"
        );
        RadioRefreshBtn.Content = AppStrings.T("Start / Next Batch", "开始收听 / 换一批");
        RadioDislikeBtn.Content = AppStrings.T("Dislike & Skip", "不喜欢并切歌");
        RadioChannelsHeader.Text = AppStrings.T("Channels", "精选频道");
        RadioChRoamTitle.Text = AppStrings.T("Personalized Roam", "私人漫游");
        RadioChRoamDesc.Text = AppStrings.T("Adapts to your favorite artists, recent plays, and dislike rules on-device.", "结合你的红心收藏、听歌足迹与本地屏蔽规则，越听越懂你。");
        RadioChMandopopTitle.Text = AppStrings.T("Mandopop", "华语流行");
        RadioChMandopopDesc.Text = AppStrings.T("Timeless Chinese ballads, urban pop hits, and expressive vocals.", "精选经典华语金曲、流行热单与细腻抒情人声。");
        RadioChWesternTitle.Text = AppStrings.T("Western Pop", "欧美流行");
        RadioChWesternDesc.Text = AppStrings.T("Chart-topping pop, R&B grooves, and synth-wave classics.", "潮流欧美热单、丝滑 R&B 律动与复古合成器流行。");
        RadioChRockTitle.Text = AppStrings.T("Rock & Indie", "摇滚与独立");
        RadioChRockDesc.Text = AppStrings.T("Electric guitars, driving drums, and live-house energy.", "炽热电吉他、澎湃鼓点与 Livehouse 现场律动。");
        RadioChFolkTitle.Text = AppStrings.T("Acoustic Folk", "民谣与原声");
        RadioChFolkDesc.Text = AppStrings.T("Warm acoustic strings and intimate storytelling lyrics.", "温暖木吉他弹唱与娓娓道来的城市故事。");
        RadioChAcgTitle.Text = AppStrings.T("ACG & Anime", "ACG 动漫");
        RadioChAcgDesc.Text = AppStrings.T("Anime themes, J-Pop melodies, and iconic game soundtracks.", "燃系动画主题曲、日系流行旋律与经典游戏原声。");
        RadioChChillTitle.Text = AppStrings.T("Chill & Focus", "轻音乐与专注");
        RadioChChillDesc.Text = AppStrings.T("Ambient piano, lo-fi beats, and serene instrumental scores.", "舒缓钢琴、Lo-Fi 节奏与沉浸式纯音乐氛围。");
        RefreshRadioChannelUi();

        // Comments & Queue drawers
        CommentsHotBtn.Content = AppStrings.T("Hot", "最热");
        CommentsLatestBtn.Content = AppStrings.T("Latest", "最新");
        if (_currentTrack is null || _currentTrack.Source == "local")
        {
            CommentsCardTitle.Text = AppStrings.T("Comments", "歌曲评论");
        }
        else
        {
            CommentsCardTitle.Text = AppStrings.T($"Comments · {_currentTrack.Name}", $"评论 · {_currentTrack.Name}");
        }
        RefreshQueueCardTitle();

        // Library, Playlist Modal & History pages
        LibraryPlayAllBtn.Content = AppStrings.T("Play All", "播放全部");
        LibraryRefreshOnlineBtn.Content = AppStrings.T("Refresh Online", "刷新在线歌单");
        RenamePlaylistBtn.Content = AppStrings.T("Rename", "重命名");
        DeletePlaylistBtn.Content = AppStrings.T("Delete Playlist", "删除歌单");
        LibraryFilterBox.PlaceholderText = AppStrings.T("Filter tracks by title, artist, or album…", "在当前歌单内搜索歌曲、歌手或专辑…");
        ScanLocalFolderBtn.Content = AppStrings.T("Scan Folder", "扫描目录");
        LocalFolderPathBox.PlaceholderText = AppStrings.T("Paste local music folder path or drag & drop audio files anywhere…", "粘贴本地音乐文件夹路径，或直接拖入音频文件…");
        PlaylistModalSourceLabel.Text = AppStrings.T("Platform (auto-detected from URL)", "来源平台（粘贴链接时自动识别）");
        ImportSrcWyBtn.Content = zh ? "小芸" : "WY";
        ImportSrcKwBtn.Content = zh ? "小蜗" : "KW";
        ImportSrcTxBtn.Content = zh ? "小秋" : "TX";
        ImportSrcKgBtn.Content = zh ? "小枸" : "KG";
        ImportSrcMgBtn.Content = zh ? "小蜜" : "MG";
        PlaylistModalCancelBtn.Content = AppStrings.T("Cancel", "取消");
        HistoryStatsTitle.Text = AppStrings.T("History & Listening Stats", "听歌足迹与统计");
        StatsTabOverviewBtn.Content = AppStrings.T("Overview", "数据总览");
        StatsTabRecentBtn.Content = AppStrings.T("Recent Plays", "最近播放");
        KpiTimeLabel.Text = AppStrings.T("Total Listening Time", "累计听歌时长");
        KpiTodayLabel.Text = AppStrings.T("Today", "今日听歌");
        KpiWeekLabel.Text = AppStrings.T("Last 7 Days", "近 7 天");
        KpiPlaysLabel.Text = AppStrings.T("Total Plays", "累计播放");
        KpiStreakLabel.Text = AppStrings.T("Streak", "连续听歌");
        StatsTrendTitle.Text = AppStrings.T("Listening Trend", "听歌趋势");
        StatsTrend7dBtn.Content = AppStrings.T("7D", "近 7 天");
        StatsTrend30dBtn.Content = AppStrings.T("30D", "近 30 天");
        StatsPeriodTitle.Text = AppStrings.T("Active Hours", "活跃时段分布");
        StatsPeriod0Label.Text = AppStrings.T("Morning (05–11)", "清晨 (05–11)");
        StatsPeriod1Label.Text = AppStrings.T("Afternoon (12–17)", "午后 (12–17)");
        StatsPeriod2Label.Text = AppStrings.T("Evening (18–22)", "傍晚 (18–22)");
        StatsPeriod3Label.Text = AppStrings.T("Late Night (23–04)", "深夜 (23–04)");
        TopArtistsHeader.Text = AppStrings.T("Top Artists", "最常听歌手");
        StatsPlayTopBtn.Content = AppStrings.T("Play All", "播放常听");
        StatsSyncPlaylistBtn.Content = AppStrings.T("Sync as Playlist", "同步为歌单");
        StatsTopTracksEmptyText.Text = AppStrings.T("Play songs for at least 15 seconds to build your listening footprint.", "单曲有效播放满 15 秒即可记录听歌足迹。");
        RecentPlayedHeader.Text = AppStrings.T("Recently Played", "最近播放记录");
        StatsRecentEmptyText.Text = AppStrings.T("No recent plays recorded yet.", "暂无最近播放记录。");

        // Settings page & 6 Segmented Tabs (macOS parity)
        SettingsPageTitle.Text = AppStrings.T("Settings", "设置");
        SettingsTabGeneralBtn.Content = AppStrings.T("General", "外观与桌面");
        SettingsTabDspBtn.Content = AppStrings.T("Audio & EQ", "音频与均衡器");
        SettingsTabShortcutsBtn.Content = AppStrings.T("Shortcuts", "快捷键");
        SettingsTabSourcesBtn.Content = AppStrings.T("Sources & Sync", "音源与云同步");
        SettingsTabStorageBtn.Content = AppStrings.T("Storage & Logs", "存储与日志");
        SettingsTabAboutLabel.Text = AppStrings.T("About", "更新与关于");
        AppearanceCardTitle.Text = AppStrings.T("Appearance & Language", "外观与语言");
        DynamicCoverColorRowLabel.Text = AppStrings.T(
            "Adapt menu accents, controls & fluid glow to album cover",
            "随专辑封面动态切换菜单文字、按钮与全局氛围配色"
        );
        DynamicBgRowLabel.Text = AppStrings.T(
            "Dynamic fluid mesh background in Now Playing",
            "沉浸播放页启用动态流光背景"
        );
        LanguageRowLabel.Text = AppStrings.T("Language", "界面语言");
        ThemeModeRowLabel.Text = AppStrings.T("Theme Mode", "主题模式");
        ThemeSeedRowLabel.Text = AppStrings.T("Brand Theme Color", "品牌主题色");
        ThemeSystemBtn.Content = AppStrings.T("System", "跟随系统");
        ThemeLightBtn.Content = AppStrings.T("Light", "浅色");
        ThemeDarkBtn.Content = AppStrings.T("Dark", "深色");

        AudioOutputCardTitle.Text = AppStrings.T("Playback Quality & Audio Output", "播放音质与音频输出");
        PlayQualityRowLabel.Text = AppStrings.T("Preferred Streaming Quality", "默认在线播放音质");
        OutputDeviceRowLabel.Text = AppStrings.T("Audio Output Device", "音频输出设备");
        RefreshOutputDevicesList();

        CustomSourceCardTitle.Text = AppStrings.T("Custom Music Source (QuickJS-NG)", "自定义音源（QuickJS-NG）");
        CustomSourceUrlBox.PlaceholderText = AppStrings.T("Paste custom source script URL (https://…) or local .js path", "粘贴自定义音源脚本 URL（https://…）");
        LoadCustomSourceBtn.Content = AppStrings.T("Load Source", "加载音源");
        ImportLocalSourceBtn.Content = AppStrings.T("Import File", "导入脚本");
        RefreshCustomSourcesBtn.Content = AppStrings.T("Update Sources", "检查并更新音源");
        AutoFailoverRowLabel.Text = AppStrings.T("Auto-failover across backup sources when active source fails", "主音源解析失败时自动切换备用音源");
        AutoQualityFallbackRowLabel.Text = AppStrings.T("Auto-downgrade quality tier when higher bitrate is unavailable", "高音质不可用时自动降级音质播放");
        ActivateCustomSourceBtn.Content = AppStrings.T("Set as Active", "设为主音源");
        RemoveCustomSourceBtn.Content = AppStrings.T("Remove Selected Source", "移除所选音源");
        InitSdkStatus();
        RefreshCustomSourcesUi();

        EqCardTitle.Text = AppStrings.T("Equalizer & Audio DSP (64-bit)", "均衡器与 64-bit 音效 DSP");
        EqPresetFlatBtn.Content = AppStrings.T("Flat", "原声");
        EqPresetBassBtn.Content = AppStrings.T("Bass", "低音");
        EqPresetVocalBtn.Content = AppStrings.T("Vocal", "人声");
        EqPresetEdmBtn.Content = AppStrings.T("EDM", "电子");
        EqPresetRockBtn.Content = AppStrings.T("Rock", "摇滚");
        EqPresetClassicalBtn.Content = AppStrings.T("Classical", "古典");
        BassBoostLabel.Text = AppStrings.T("Bass Boost (85Hz)", "低音增强 (85Hz)");
        LoudnessGainLabel.Text = AppStrings.T("Loudness Gain", "响度增益");
        VolumeNormRowLabel.Text = AppStrings.T("Adaptive Loudness Normalization", "自适应响度均衡");

        CloudSyncCardTitle.Text = AppStrings.T("Cloud Sync (6 Modules)", "6 模块双向云同步");
        SyncSourcesLabel.Text = AppStrings.T("Sync custom source scripts and subscription URLs with trusted devices", "与受信任的设备同步自定义音源脚本和订阅链接");
        SyncServerUrlBox.PlaceholderText = AppStrings.T("https://sync.example.com", "同步服务器地址（https://…）");
        SyncSecretBox.PlaceholderText = AppStrings.T("Pair code / key", "配对密钥 / 口令");
        SyncDeviceNameBox.PlaceholderText = AppStrings.T("Device name", "设备名称");
        SyncPairBtn.Content = AppStrings.T("Pair & Sync", "配对并同步");
        SyncNowBtn.Content = AppStrings.T("Sync Now", "立即同步");
        SyncUnpairBtn.Content = AppStrings.T("Unpair", "解除配对");
        if (_syncClient is not null) RefreshSyncUi(_syncClient.Snapshot);

        // Storage, Cache, Backup & Logs tab
        CacheCardTitle.Text = AppStrings.T("Audio & Cover Cache", "音频与封面缓存");
        CacheLimitRowLabel.Text = AppStrings.T("Max Audio Cache Size", "音频缓存上限");
        ClearAudioCacheBtn.Content = AppStrings.T("Clear Audio Cache", "清理音频缓存");
        ClearArtworkCacheBtn.Content = AppStrings.T("Clear Cover Cache", "清理封面缓存");
        RefreshCacheStatsUi();
        BackupCardTitle.Text = AppStrings.T("Data Backup & Restore", "本地数据备份与恢复");
        BackupCardSubtitle.Text = AppStrings.T("Export playlists, listening stats, settings, and taste rules to Documents\\Xmusic.", "将歌单、听歌足迹、设置与口味规则导出至 Documents\\Xmusic。");
        ExportBackupBtn.Content = AppStrings.T("Export Backup", "导出备份");
        ImportBackupBtn.Content = AppStrings.T("Import Latest Backup", "导入最新备份");
        LogsCardTitle.Text = AppStrings.T("Runtime Diagnostic Logs", "运行诊断日志");
        LogsRefreshBtn.Content = AppStrings.T("Refresh", "刷新");
        LogsCopyBtn.Content = AppStrings.T("Copy", "复制");
        LogsExportBtn.Content = AppStrings.T("Export", "导出日志");
        LogsOpenFolderBtn.Content = AppStrings.T("Folder", "打开目录");
        LogsClearBtn.Content = AppStrings.T("Clear", "清空");
        LogsFilterAllBtn.Content = AppStrings.T("All", "全部");
        LogsFilterErrorBtn.Content = AppStrings.T("Errors", "错误与警告");
        LogsFilterPlaybackBtn.Content = AppStrings.T("Playback", "播放与音源");
        LogsFilterOtherBtn.Content = AppStrings.T("Other", "其他");
        LogsSearchBox.PlaceholderText = AppStrings.T("Filter logs…", "搜索日志关键词…");
        RefreshLogsUi();

        DesktopIntegrationTitle.Text = AppStrings.T("Lyrics & Desktop Integration", "歌词与桌面集成");
        LyricTranslationRowLabel.Text = AppStrings.T("Show translated lyrics when available", "显示双语歌词翻译（如有）");
        DesktopLyricsRowLabel.Text = AppStrings.T("Desktop Floating Lyrics (Always-on-top)", "桌面悬浮歌词（始终置顶）");
        DesktopLyricsLockRowLabel.Text = AppStrings.T("Lock Desktop Lyrics (Click-through)", "锁定桌面歌词（鼠标穿透）");
        DesktopLyricsFontRowLabel.Text = AppStrings.T("Desktop Lyrics Font Size", "桌面歌词字号");
        SavePlayTimeRowLabel.Text = AppStrings.T("Save playback progress on exit & restore on launch", "退出时保存播放进度，重启后继续播放");
        MinimizeToTrayRowLabel.Text = AppStrings.T("Minimize to System Tray when closing window", "关闭窗口时最小化到系统托盘");

        // Dedicated Shortcuts Settings Tab
        GlobalShortcutsCardTitle.Text = AppStrings.T("Global Media Hotkeys", "全局媒体热键");
        GlobalHotkeysRowLabel.Text = AppStrings.T("Enable system-wide global hotkeys (active even in background)", "启用系统级全局快捷键（后台运行时生效）");
        ShortcutGlobalPlayLabel.Text = AppStrings.T("Play / Pause", "播放 / 暂停");
        ShortcutGlobalPrevLabel.Text = AppStrings.T("Previous Track", "上一首");
        ShortcutGlobalNextLabel.Text = AppStrings.T("Next Track", "下一首");
        ShortcutGlobalLyricsLabel.Text = AppStrings.T("Toggle Desktop Floating Lyrics", "开关桌面悬浮歌词");
        AppShortcutsCardTitle.Text = AppStrings.T("In-App Shortcuts", "应用内快捷键");
        ShortcutCmdPaletteLabel.Text = AppStrings.T("Quick Command & Page Jump", "全局命令面板与快速跳转");
        ShortcutSpacePlayLabel.Text = AppStrings.T("Play / Pause Current Track", "播放 / 暂停当前歌曲");
        ShortcutEscLabel.Text = AppStrings.T("Collapse Now Playing / Close Drawer", "收起全屏播放页 / 关闭弹窗");
        ShortcutSearchNavLabel.Text = AppStrings.T("Select Search Suggestion", "选择搜索联想词");

        AudioMotionCardTitle.Text = AppStrings.T("Visual Effects & Motion", "视觉特效与界面动效");
        WasapiExclusiveRowLabel.Text = AppStrings.T("WASAPI Exclusive Mode (Bit-perfect Hi-Fi)", "WASAPI 独占模式（源码直出 Hi-Fi）");
        ProgressEffectRowLabel.Text = AppStrings.T("Progress Bar Effect", "进度条动效");
        InterfaceMotionRowLabel.Text = AppStrings.T("Interface Motion", "界面动效风格");
        EffectWaveBtn.Content = AppStrings.T("Wave", "液态波浪");
        EffectBarsBtn.Content = AppStrings.T("Spectrum", "频谱胶囊");
        EffectOffBtn.Content = AppStrings.T("Static", "静态细条");
        RefreshMotionTelemetry();

        UpdateChannelRowLabel.Text = AppStrings.T("Update Channel", "更新通道");
        ChannelStableBtn.Content = AppStrings.T("Stable", "稳定版");
        ChannelDevBtn.Content = AppStrings.T("Dev Preview", "开发预览版");
        AutoCheckRowLabel.Text = AppStrings.T("Automatically check for updates", "自动检查更新");
        AutoDownloadRowLabel.Text = AppStrings.T("Download in background and install on quit", "后台静默下载并在退出时安装");
        RefreshUpdateUi();

        // Localize On/Off state labels on all ToggleSwitch controls so OS locale never bleeds through
        string onText = AppStrings.T("On", "开");
        string offText = AppStrings.T("Off", "关");
        ToggleSwitch[] toggles =
        [
            DynamicCoverColorToggle,
            DynamicBgToggle,
            LyricTranslationToggle,
            SavePlayTimeToggle,
            AutoFailoverToggle,
            AutoSwitchQualityToggle,
            SyncSourcesToggle,
            EqEnabledToggle,
            VolumeNormToggle,
            DesktopLyricsToggle,
            DesktopLyricsLockToggle,
            MinimizeToTrayToggle,
            GlobalHotkeysToggle,
            WasapiExclusiveToggle,
            AutoCheckToggle,
            AutoDownloadToggle,
        ];
        foreach (var sw in toggles)
        {
            sw.OnContent = onText;
            sw.OffContent = offText;
        }

        // Dock, Now Playing, Mini Player, Command Palette & Desktop Lyrics
        if (_currentTrack is null)
        {
            DockTrackTitle.Text = AppStrings.T("Not Playing", "未在播放");
            DockTrackSubtitle.Text = AppStrings.T("Select a song to play", "选择歌曲开始播放");
            NowPlayingTitle.Text = AppStrings.T("Not Playing", "未在播放");
        }
        SyncMiniPlayerState();
        ToolTipService.SetToolTip(CloseNowPlayingBtn, AppStrings.T("Collapse Now Playing (Esc)", "收起播放页 (Esc)"));
        CommandPaletteInput.PlaceholderText = AppStrings.T("Type a command or jump to page… (Esc to close)", "输入命令或快速跳转页面…（按 Esc 关闭）");
        _desktopLyrics?.RefreshLocalization();

        RefreshSidebarPlaylists();
        RefreshLibraryView();
        if (HistoryStatsPage.Visibility == Visibility.Visible)
        {
            RefreshHistoryStatsView(force: true);
        }
        else
        {
            _lastTopArtistsSig = string.Empty;
        }
    }

    // MARK: - 5-Band Parametric EQ & Audio DSP

    private void OnEqToggleChanged(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        CommitEqFromUi();
    }

    private void OnEqSliderChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        CommitEqFromUi(presetId: "custom");
    }

    private void OnSelectEqPresetClick(object sender, RoutedEventArgs e)
    {
        if (sender is not Button btn || btn.Tag is not string presetId) return;
        var preset = EqPresets.Find(presetId);
        _isSyncingSettingsControls = true;
        try
        {
            EqEnabledToggle.IsOn = presetId != "flat";
            EqBand0Slider.Value = preset.BandsMb[0] / 100.0;
            EqBand1Slider.Value = preset.BandsMb[1] / 100.0;
            EqBand2Slider.Value = preset.BandsMb[2] / 100.0;
            EqBand3Slider.Value = preset.BandsMb[3] / 100.0;
            EqBand4Slider.Value = preset.BandsMb[4] / 100.0;
            BassBoostSlider.Value = preset.BassBoostPermille;
            LoudnessSlider.Value = preset.LoudnessGainMb;
        }
        finally
        {
            _isSyncingSettingsControls = false;
        }
        CommitEqFromUi(presetId);
    }

    private void CommitEqFromUi(string? presetId = null)
    {
        int[] bands =
        [
            (int)Math.Round(EqBand0Slider.Value * 100),
            (int)Math.Round(EqBand1Slider.Value * 100),
            (int)Math.Round(EqBand2Slider.Value * 100),
            (int)Math.Round(EqBand3Slider.Value * 100),
            (int)Math.Round(EqBand4Slider.Value * 100),
        ];
        _settings = _settings with
        {
            EqEnabled = EqEnabledToggle.IsOn,
            EqPreset = presetId ?? _settings.EqPreset,
            EqBands = bands,
            BassBoost = (int)Math.Round(BassBoostSlider.Value),
            LoudnessGain = (int)Math.Round(LoudnessSlider.Value),
            VolumeNorm = VolumeNormToggle.IsOn,
        };
        PushDspParametersToAudio();
        SaveAppSettings();
    }

    private void PushDspParametersToAudio()
    {
        int[] b = _settings.EqBands.Length == 5 ? _settings.EqBands : [0, 0, 0, 0, 0];
        var dspParams = new DspParameters(
            _settings.EqEnabled, b[0], b[1], b[2], b[3], b[4],
            _settings.BassBoost, _settings.LoudnessGain, _settings.VolumeNorm
        );
        _audio.UpdateDsp(dspParams);

        static string FormatBandDb(int centiDb)
        {
            double db = centiDb / 100.0;
            return Math.Abs(db) < 0.05 ? "0.0 dB" : $"{db:+0.0;-0.0;0.0} dB";
        }

        EqBand0ValText.Text = FormatBandDb(b[0]);
        EqBand1ValText.Text = FormatBandDb(b[1]);
        EqBand2ValText.Text = FormatBandDb(b[2]);
        EqBand3ValText.Text = FormatBandDb(b[3]);
        EqBand4ValText.Text = FormatBandDb(b[4]);

        SetPillActive(EqPresetFlatBtn, _settings.EqPreset == "flat");
        SetPillActive(EqPresetBassBtn, _settings.EqPreset == "bass");
        SetPillActive(EqPresetVocalBtn, _settings.EqPreset == "vocal");
        SetPillActive(EqPresetEdmBtn, _settings.EqPreset == "electronic");
        SetPillActive(EqPresetRockBtn, _settings.EqPreset == "rock");
        SetPillActive(EqPresetClassicalBtn, _settings.EqPreset == "classical");

        bool isLight = RootGrid.ActualTheme == ElementTheme.Light;
        var accentRgb = CoverPaletteCalculator.AdjustForThemeReadability(_effectiveAccentRgb, isLight);
        var accent = Color.FromArgb(255, accentRgb.R, accentRgb.G, accentRgb.B);
        EqCurveView?.UpdateCurve(dspParams, accent, isLight);
    }

    // MARK: - 6-Module Cloud Sync & Full Backup

    private void OnSyncSourcesToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls || _syncClient is null) return;
        _syncClient.SetModuleEnabled(SyncModules.UserApis, SyncSourcesToggle.IsOn);
    }

    private async void OnSyncPairClick(object sender, RoutedEventArgs e)
    {
        if (_syncClient is null) return;
        SyncPairBtn.IsEnabled = false;
        try
        {
            await _syncClient.PairAsync(SyncServerUrlBox.Text, SyncSecretBox.Password, SyncDeviceNameBox.Text);
            if (!_syncClient.IsPaired) return;
            SyncSecretBox.Password = string.Empty;
            ShowToast(_syncClient.Snapshot.LastError is { } error
                ? AppStrings.T($"Paired, but sync failed: {error}", $"已配对，同步失败：{error}")
                : AppStrings.T("Paired & synced with cloud server", "云同步配对并同步成功"));
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Sync pair failed: {ex.Message}", $"配对失败：{ex.Message}"), durationSec: 4.5);
        }
        finally
        {
            SyncPairBtn.IsEnabled = true;
        }
    }

    private async void OnSyncNowClick(object sender, RoutedEventArgs e)
    {
        if (_syncClient is null || !_syncClient.IsPaired)
        {
            ShowToast(AppStrings.T("Pair with a sync server first", "请先配对云同步服务器"));
            return;
        }
        await _syncClient.SyncAllAsync();
        if (!_syncClient.IsPaired) return;
        var state = _syncClient.Snapshot;
        ShowToast(state.LastError is { } error
            ? AppStrings.T($"Cloud sync failed: {error}", $"云同步失败：{error}")
            : state.StatsRequirePairing
                ? AppStrings.T("Other modules synced. Pair again to sync listening stats.", "其他模块已同步。请重新配对以同步听歌统计。")
                : AppStrings.T("Cloud sync completed", "云同步完成"));
    }

    private void OnSyncUnpairClick(object sender, RoutedEventArgs e)
    {
        _syncClient?.Unpair();
        ShowToast(AppStrings.T("Unpaired from sync server", "已解除云同步配对"));
    }

    private void RefreshSyncUi(SyncStateSnapshot snap)
    {
        if (!snap.IsPaired)
        {
            SyncStatusText.Text = AppStrings.T("Not paired with sync-server", "未配对云同步服务器");
            SyncNowBtn.IsEnabled = false;
            SyncUnpairBtn.IsEnabled = false;
            return;
        }
        string conn = snap.IsConnected ? AppStrings.T("Live WS Connected", "实时在线") : AppStrings.T("Reconnecting", "重连中");
        string synced = snap.LastSyncAt > 0
            ? DateTimeOffset.FromUnixTimeMilliseconds(snap.LastSyncAt).ToLocalTime().ToString("HH:mm:ss")
            : "-";
        string err = string.IsNullOrEmpty(snap.LastError) ? string.Empty : $" · {snap.LastError}";
        string migration = snap.StatsRequirePairing ? AppStrings.T(
            "\nListening stats are saved locally. Pair again to keep the previous device’s cloud history and sync new plays.",
            "\n旧版听歌统计已保留。请重新配对以保留云端历史并同步新增播放，其他模块照常同步。") : string.Empty;
        string devCount = AppStrings.T($"{snap.DeviceCount} devices", $"{snap.DeviceCount} 台设备");
        SyncStatusText.Text = $"{snap.ServerUrl} ({snap.DeviceName}) · {conn} · {devCount} · {synced}{err}{migration}";
        if (string.IsNullOrWhiteSpace(SyncServerUrlBox.Text)) SyncServerUrlBox.Text = snap.ServerUrl;
        if (string.IsNullOrWhiteSpace(SyncDeviceNameBox.Text)) SyncDeviceNameBox.Text = snap.DeviceName;
        SyncNowBtn.IsEnabled = !snap.IsSyncing;
        SyncUnpairBtn.IsEnabled = true;
    }

    private static string BackupFolder => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
        "Xmusic"
    );

    private void OnExportBackupClick(object sender, RoutedEventArgs e)
    {
        if (_storage is null || _playlists is null || _stats is null) return;
        try
        {
            Directory.CreateDirectory(BackupFolder);
            string file = Path.Combine(BackupFolder, $"xmusic-backup-{DateTime.Now:yyyyMMdd-HHmmss}.json");
            string json = BackupCodec.ExportAllBackupJson(_storage, _playlists, _stats, _settings);
            File.WriteAllText(file, json);
            ShowToast(AppStrings.T($"Backup exported to Documents\\Xmusic", "备份已导出至 Documents\\Xmusic"), durationSec: 4.0);
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Export failed: {ex.Message}", $"导出失败：{ex.Message}"), durationSec: 4.5);
        }
    }

    private void OnImportBackupClick(object sender, RoutedEventArgs e)
    {
        if (_storage is null || _playlists is null || _stats is null) return;
        try
        {
            if (!Directory.Exists(BackupFolder))
            {
                ShowToast(AppStrings.T("No backup files found in Documents\\Xmusic", "Documents\\Xmusic 中未找到备份文件"));
                return;
            }
            var latest = new DirectoryInfo(BackupFolder)
                .GetFiles("*.json")
                .OrderByDescending(f => f.LastWriteTimeUtc)
                .FirstOrDefault();
            if (latest is null)
            {
                ShowToast(AppStrings.T("No backup files found in Documents\\Xmusic", "Documents\\Xmusic 中未找到备份文件"));
                return;
            }
            string json = File.ReadAllText(latest.FullName);
            var (plCount, _) = BackupCodec.ImportBackupJson(
                json,
                _storage,
                _playlists,
                _stats,
                onSettingsRestored: (restored, _) =>
                {
                    _settings = _settingsBaseline = restored;
                    ApplyLoadedSettingsToUi();
                },
                tasteProfile: _tasteProfile,
                syncClient: _syncClient);
            RefreshLibraryView();
            RefreshHistoryStatsView(force: true);
            ShowToast(AppStrings.T($"Restored {plCount} playlists from {latest.Name}", $"已从 {latest.Name} 恢复 {plCount} 个歌单"));
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Import failed: {ex.Message}", $"导入失败：{ex.Message}"), durationSec: 4.5);
        }
    }
}
