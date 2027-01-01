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
    private XmusicSyncClient? _syncClient;
    private AppSettings _settings = new();
    private string _activeLibraryListId = PlaylistRepository.ListIdLove;
    private string _activeLibraryMode = "favorites"; // "favorites" | "local" | "playlists"
    private bool _isSyncingSettingsControls;
    private long _lastStatsTickMs;

    private readonly ObservableCollection<TrackRowVm> _libraryRows = [];
    private readonly ObservableCollection<UserPlaylistRowVm> _userPlaylistRows = [];
    private readonly ObservableCollection<ArtistStatRowVm> _topArtistRows = [];
    private readonly ObservableCollection<TrackRowVm> _historyRecentRows = [];

    private void InitializeM2AStorageAndState()
    {
        LibraryTracksList.ItemsSource = _libraryRows;
        UserPlaylistsList.ItemsSource = _userPlaylistRows;
        StatsTopArtistsList.ItemsSource = _topArtistRows;
        StatsRecentList.ItemsSource = _historyRecentRows;

        try
        {
            _storage = new XmusicStorageEngine(Program.AppDataDir);
            _playlists = new PlaylistRepository(_storage);
            _stats = new ListeningStatsRepository(_storage);

            string? rawSettings = _storage.GetItem(SettingsCodec.KeySetting);
            _settings = SettingsCodec.ParseSettingsJson(rawSettings);

            var tokenStore = new WindowsDpapiSyncTokenStore(Program.AppDataDir);
            _syncClient = new XmusicSyncClient(
                _storage,
                _playlists,
                _stats,
                tokenStore,
                getSettings: () => _settings,
                applySettings: (next, _) => DispatcherQueue.TryEnqueue(() =>
                {
                    _settings = next;
                    ApplyLoadedSettingsToUi();
                }),
                exportUserApis: () => _userApiPool?.ExportSyncPayload() ?? new System.Text.Json.Nodes.JsonObject(),
                applyUserApis: payload => _userApiPool?.ApplyRemotePayload(payload)
            );

            _playlists.PlaylistsChanged += () => DispatcherQueue.TryEnqueue(() =>
            {
                RefreshLibraryView();
                RefreshFavoriteButtonState();
            });
            _playlists.LocalPlaylistMutated += () => _syncClient?.MarkModuleDirty(SyncModules.Playlists);
            _stats.StatsChanged += () =>
            {
                _syncClient?.MarkModuleDirty(SyncModules.ListeningStats);
                DispatcherQueue.TryEnqueue(RefreshHistoryStatsView);
            };
            _syncClient.StateChanged += snap => DispatcherQueue.TryEnqueue(() => RefreshSyncUi(snap));

            ApplyLoadedSettingsToUi();
            RefreshSyncUi(_syncClient.Snapshot);
            _syncClient.StartIfPaired();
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
            string? existing = _storage.GetItem(SettingsCodec.KeySetting);
            string merged = SettingsCodec.MergeSettingsJson(existing, _settings);
            _storage.SetItem(SettingsCodec.KeySetting, merged);
            if (markSyncDirty)
            {
                _syncClient?.MarkModuleDirty(SyncModules.Settings);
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
            WasapiExclusiveToggle.IsOn = _settings.WinWasapiExclusive;
            _audio.SetOutputConfiguration(_settings.WinOutputDeviceId, _settings.WinWasapiExclusive);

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
            RefreshLibraryView();
            RefreshHistoryStatsView();
        }
        finally
        {
            _isSyncingSettingsControls = false;
        }
    }

    private void UpdatePlayModeIcon()
    {
        PlayModeIcon.Glyph = _playMode switch
        {
            PlayMode.Random => "\uE8B1",
            PlayMode.SingleLoop => "\uE8ED",
            PlayMode.ListOrder => "\uE8FD",
            _ => "\uE8EE",
        };
    }

    // MARK: - Library & History Navigation

    private void OnNavFavoritesClick(object sender, RoutedEventArgs e)
    {
        _activeLibraryMode = "favorites";
        _activeLibraryListId = PlaylistRepository.ListIdLove;
        ShowPage(LibraryPage);
        RefreshLibraryView();
    }

    private void OnNavLocalMusicClick(object sender, RoutedEventArgs e)
    {
        _activeLibraryMode = "local";
        _activeLibraryListId = PlaylistRepository.ListIdLocal;
        ShowPage(LibraryPage);
        RefreshLibraryView();
    }

    private void OnNavMyPlaylistsClick(object sender, RoutedEventArgs e)
    {
        _activeLibraryMode = "playlists";
        var lists = _playlists?.GetUserPlaylists() ?? Array.Empty<UserPlaylistInfo>();
        if (lists.Count > 0 && !lists.Any(p => p.Id == _activeLibraryListId))
        {
            _activeLibraryListId = lists[0].Id;
        }
        ShowPage(LibraryPage);
        RefreshLibraryView();
    }

    private void OnNavHistoryClick(object sender, RoutedEventArgs e)
    {
        ShowPage(HistoryStatsPage);
        RefreshHistoryStatsView();
    }

    private void RefreshLibraryView()
    {
        if (_playlists is null) return;

        bool isPlaylistsMode = _activeLibraryMode == "playlists";
        bool isLocalMode = _activeLibraryMode == "local";

        LibraryLocalBar.Visibility = isLocalMode ? Visibility.Visible : Visibility.Collapsed;
        LibraryCreatePlaylistBar.Visibility = isPlaylistsMode ? Visibility.Visible : Visibility.Collapsed;
        LibraryPlaylistsCol.Width = isPlaylistsMode ? new GridLength(220) : new GridLength(0);

        if (isPlaylistsMode)
        {
            var lists = _playlists.GetUserPlaylists();
            _userPlaylistRows.Clear();
            foreach (var pl in lists)
            {
                _userPlaylistRows.Add(new UserPlaylistRowVm(pl.Id, pl.Name, _playlists.GetTrackCount(pl.Id)));
            }
            var selected = lists.FirstOrDefault(p => p.Id == _activeLibraryListId) ?? lists.FirstOrDefault();
            if (selected is not null)
            {
                _activeLibraryListId = selected.Id;
                LibraryPageTitle.Text = selected.Name;
                DeletePlaylistBtn.Visibility = Visibility.Visible;
            }
            else
            {
                LibraryPageTitle.Text = AppStrings.T("My Playlists", "自建歌单");
                DeletePlaylistBtn.Visibility = Visibility.Collapsed;
            }
        }
        else
        {
            DeletePlaylistBtn.Visibility = Visibility.Collapsed;
            LibraryPageTitle.Text = isLocalMode
                ? AppStrings.T("Local Music", "本地音乐")
                : AppStrings.T("Favorites", "我喜欢的音乐");
        }

        var tracks = (isPlaylistsMode && _playlists.GetUserPlaylists().Count == 0)
            ? Array.Empty<MusicTrack>()
            : _playlists.GetTracks(_activeLibraryListId);

        _libraryRows.Clear();
        for (int i = 0; i < tracks.Count; i++)
        {
            _libraryRows.Add(new TrackRowVm(i + 1, tracks[i]));
        }
        LibraryPageSubtitle.Text = AppStrings.T($"{tracks.Count} tracks", $"共 {tracks.Count} 首歌曲");
    }

    private void RefreshHistoryStatsView()
    {
        if (_stats is null || _playlists is null) return;
        var snap = _stats.GetSnapshot();
        KpiPlaysValue.Text = snap.TotalPlays.ToString();
        KpiTimeValue.Text = (snap.TotalSeconds / 60).ToString();
        KpiTodayValue.Text = (snap.TodaySeconds / 60).ToString();
        KpiStreakValue.Text = snap.StreakDays.ToString();

        _topArtistRows.Clear();
        for (int i = 0; i < snap.TopArtists.Count; i++)
        {
            var a = snap.TopArtists[i];
            _topArtistRows.Add(new ArtistStatRowVm(i + 1, a.Singer, a.PlayCount, a.TotalSeconds));
        }

        var recent = _playlists.GetTracks(PlaylistRepository.ListIdDefault);
        _historyRecentRows.Clear();
        for (int i = 0; i < recent.Count; i++)
        {
            _historyRecentRows.Add(new TrackRowVm(i + 1, recent[i]));
        }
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

    private void OnHistoryTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is TrackRowVm row)
        {
            SetQueueAndPlay(_historyRecentRows.Select(r => r.Track).ToList(), row.Track);
        }
    }

    private void OnCreatePlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null) return;
        string name = NewPlaylistNameBox.Text.Trim();
        if (name.Length == 0) name = AppStrings.T("New Playlist", "新建歌单");
        var created = _playlists.CreateUserPlaylist(name, _currentTrack is not null ? [_currentTrack] : null);
        NewPlaylistNameBox.Text = string.Empty;
        _activeLibraryListId = created.Id;
        RefreshLibraryView();
        ShowToast(AppStrings.T($"Created playlist: {created.Name}", $"已创建歌单：{created.Name}"));
    }

    private void OnUserPlaylistSelected(object sender, SelectionChangedEventArgs e)
    {
        if (UserPlaylistsList.SelectedItem is UserPlaylistRowVm vm && _activeLibraryListId != vm.Id)
        {
            _activeLibraryListId = vm.Id;
            RefreshLibraryView();
        }
    }

    private void OnDeleteSelectedPlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null || _activeLibraryMode != "playlists") return;
        if (_playlists.DeleteUserPlaylist(_activeLibraryListId))
        {
            _activeLibraryListId = _playlists.GetUserPlaylists().FirstOrDefault()?.Id ?? PlaylistRepository.ListIdLove;
            RefreshLibraryView();
            ShowToast(AppStrings.T("Playlist deleted", "已删除歌单"));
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
        if (fav)
        {
            Visuals.Motion.AnimateLikeBurst(DockFavoriteBtn);
        }
        ShowToast(fav
            ? AppStrings.T($"Added to Favorites: {_currentTrack.Name}", $"已加入我喜欢的音乐：{_currentTrack.Name}")
            : AppStrings.T("Removed from Favorites", "已取消收藏"));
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
    }

    private void OnSelectThemeSeedClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string seedId)
        {
            _settings = _settings with { ThemeSeedId = seedId };
            ApplyThemeSeed(seedId);
            SaveAppSettings();
            ShowToast(AppStrings.T($"Theme color: {seedId}", $"已切换主题色：{seedId}"));
        }
    }

    private void ApplyThemeSeed(string seedId)
    {
        var seed = XmusicThemeSeeds.Find(seedId);
        var color = Color.FromArgb(255, seed.R, seed.G, seed.B);
        var darkColor = Color.FromArgb(255, (byte)(seed.R * 0.85), (byte)(seed.G * 0.85), (byte)(seed.B * 0.85));
        var brush = new SolidColorBrush(color);
        var darkBrush = new SolidColorBrush(darkColor);

        if (Application.Current.Resources is ResourceDictionary res)
        {
            void UpdateDict(ResourceDictionary d, SolidColorBrush primary)
            {
                d["AccentFillColorDefaultBrush"] = primary;
                d["AccentFillColorSecondaryBrush"] = brush;
                d["SliderTrackValueFill"] = primary;
                d["SliderThumbBackground"] = primary;
                d["ToggleSwitchFillOn"] = primary;
            }
            UpdateDict(res, RootGrid.ActualTheme == ElementTheme.Light ? darkBrush : brush);
            if (res.ThemeDictionaries.TryGetValue("Light", out var lightObj) && lightObj is ResourceDictionary lightDict)
            {
                UpdateDict(lightDict, darkBrush);
            }
            if (res.ThemeDictionaries.TryGetValue("Default", out var darkObj) && darkObj is ResourceDictionary darkDict)
            {
                UpdateDict(darkDict, brush);
            }
        }

        DockProgressBar.AccentColor = color;
        DockProgressBar.ForceRedraw();
        FluidBg.SetAccentColor(seed.R, seed.G, seed.B);
    }

    private void RefreshThemeAndLanguageButtons()
    {
        var accent = Application.Current.Resources["AccentButtonStyle"] as Style;
        var normal = Application.Current.Resources["DefaultButtonStyle"] as Style;
        LangZhBtn.Style = AppStrings.IsChinese ? accent : normal;
        LangEnBtn.Style = !AppStrings.IsChinese ? accent : normal;
        ThemeSystemBtn.Style = _settings.ThemeMode == ThemeMode.System ? accent : normal;
        ThemeLightBtn.Style = _settings.ThemeMode == ThemeMode.Light ? accent : normal;
        ThemeDarkBtn.Style = _settings.ThemeMode == ThemeMode.Dark ? accent : normal;
    }

    private void ApplyLocalization()
    {
        SectionDiscoverLabel.Text = AppStrings.T("DISCOVER", "发现音乐");
        SectionLibraryLabel.Text = AppStrings.T("LIBRARY", "我的曲库");
        NavSearchLabel.Text = AppStrings.T("Search", "搜索");
        NavSongListsLabel.Text = AppStrings.T("Song Lists", "歌单广场");
        NavLeaderboardsLabel.Text = AppStrings.T("Leaderboards", "排行榜");
        NavPrivateRadioLabel.Text = AppStrings.T("Private Radio", "私人电台");
        RadioPageTitle.Text = AppStrings.T("Private Radio", "私人电台");
        RadioRefreshBtn.Content = AppStrings.T("Refresh Radio", "换一批");
        RadioDislikeBtn.Content = AppStrings.T("Dislike & Skip", "不喜欢并切歌");
        CommentsHotBtn.Content = AppStrings.T("Hot", "最热");
        CommentsLatestBtn.Content = AppStrings.T("Latest", "最新");
        NavFavoritesLabel.Text = AppStrings.T("Favorites", "我喜欢的音乐");
        NavHistoryLabel.Text = AppStrings.T("History & Stats", "听歌足迹");
        NavLocalMusicLabel.Text = AppStrings.T("Local Music", "本地音乐");
        NavMyPlaylistsLabel.Text = AppStrings.T("My Playlists", "自建歌单");
        NavSettingsLabel.Text = AppStrings.T("Settings", "设置");

        SearchInputBox.PlaceholderText = AppStrings.T("Search songs, artists, albums across 5 platforms…", "跨五平台搜索歌曲、歌手、专辑…");
        SearchSubmitBtn.Content = AppStrings.T("Search", "搜索");
        LibraryPlayAllBtn.Content = AppStrings.T("Play All", "播放全部");
        DeletePlaylistBtn.Content = AppStrings.T("Delete Playlist", "删除歌单");
        CreatePlaylistBtn.Content = AppStrings.T("Create Playlist", "新建歌单");
        ScanLocalFolderBtn.Content = AppStrings.T("Scan Folder", "扫描目录");
        HistoryStatsTitle.Text = AppStrings.T("History & Listening Stats", "听歌足迹与统计");
        KpiPlaysLabel.Text = AppStrings.T("Total Plays", "累计播放");
        KpiTimeLabel.Text = AppStrings.T("Total Minutes", "累计分钟");
        KpiTodayLabel.Text = AppStrings.T("Today (min)", "今日(分钟)");
        KpiStreakLabel.Text = AppStrings.T("Streak (days)", "连续听歌(天)");
        TopArtistsHeader.Text = AppStrings.T("Top Artists", "最常听歌手");
        RecentPlayedHeader.Text = AppStrings.T("Recently Played", "最近播放");

        SettingsPageTitle.Text = AppStrings.T("Settings", "设置");
        AppearanceCardTitle.Text = AppStrings.T("Appearance & Language", "外观与语言");
        LanguageRowLabel.Text = AppStrings.T("Language", "界面语言");
        ThemeModeRowLabel.Text = AppStrings.T("Theme Mode", "主题模式");
        ThemeSeedRowLabel.Text = AppStrings.T("Brand Theme Color", "品牌主题色");
        ThemeSystemBtn.Content = AppStrings.T("System", "跟随系统");
        ThemeLightBtn.Content = AppStrings.T("Light", "浅色");
        ThemeDarkBtn.Content = AppStrings.T("Dark", "深色");
        CustomSourceCardTitle.Text = AppStrings.T("Custom Music Source (QuickJS-NG)", "自定义音源（QuickJS-NG）");
        LoadCustomSourceBtn.Content = AppStrings.T("Load Source", "加载音源");
        EqCardTitle.Text = AppStrings.T("Equalizer & Audio DSP (64-bit)", "均衡器与 64-bit 音效 DSP");
        CloudSyncCardTitle.Text = AppStrings.T("Cloud Sync & Backup (6 Modules)", "6 模块双向云同步与备份");
        SyncPairBtn.Content = AppStrings.T("Pair & Sync", "配对并同步");
        SyncNowBtn.Content = AppStrings.T("Sync Now", "立即同步");
        SyncUnpairBtn.Content = AppStrings.T("Unpair", "解除配对");
        ExportBackupBtn.Content = AppStrings.T("Export Backup", "导出备份");
        ImportBackupBtn.Content = AppStrings.T("Import Latest Backup", "导入最新备份");
        EffectWaveBtn.Content = AppStrings.T("Wave", "液态波浪");
        EffectBarsBtn.Content = AppStrings.T("Spectrum", "频谱胶囊");
        EffectOffBtn.Content = AppStrings.T("Static", "静态细条");
        CloseNowPlayingBtn.Content = AppStrings.T("Close (Esc)", "收起 (Esc)");
        DesktopIntegrationTitle.Text = AppStrings.T("Desktop Integration & Hotkeys", "桌面集成与全局热键");
        DesktopLyricsToggle.Header = AppStrings.T("Desktop Floating Lyrics (Always-on-top)", "桌面悬浮歌词（始终置顶）");
        DesktopLyricsLockToggle.Header = AppStrings.T("Lock Desktop Lyrics (Click-through)", "锁定桌面歌词（鼠标穿透）");
        MinimizeToTrayToggle.Header = AppStrings.T("Minimize to System Tray when closing window", "关闭窗口时最小化到系统托盘");
        GlobalHotkeysToggle.Header = AppStrings.T("Global Hotkeys (Ctrl+Alt+Space / ← / → / L)", "全局媒体快捷键 (Ctrl+Alt+Space / ← / → / L)");

        RefreshLibraryView();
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
        ShowToast(AppStrings.T($"EQ Preset: {preset.NameEn}", $"已应用音效预设：{preset.NameZh}"));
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
        _audio.UpdateDsp(new DspParameters(
            _settings.EqEnabled, b[0], b[1], b[2], b[3], b[4],
            _settings.BassBoost, _settings.LoudnessGain, _settings.VolumeNorm
        ));
    }

    // MARK: - 6-Module Cloud Sync & Full Backup

    private async void OnSyncPairClick(object sender, RoutedEventArgs e)
    {
        if (_syncClient is null) return;
        SyncPairBtn.IsEnabled = false;
        try
        {
            await _syncClient.PairAsync(SyncServerUrlBox.Text, SyncSecretBox.Password, SyncDeviceNameBox.Text);
            SyncSecretBox.Password = string.Empty;
            ShowToast(AppStrings.T("Paired & synced with cloud server", "云同步配对并同步成功"));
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
        ShowToast(AppStrings.T("Cloud sync completed", "云同步完成"));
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
        SyncStatusText.Text = $"{snap.ServerUrl} ({snap.DeviceName}) · {conn} · {snap.DeviceCount} devices · {synced}{err}";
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
            ShowToast($"Export failed: {ex.Message}", durationSec: 4.5);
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
            var (plCount, _) = BackupCodec.ImportBackupJson(json, _storage, _playlists, _stats, (restored, _) =>
            {
                _settings = restored;
                ApplyLoadedSettingsToUi();
            });
            RefreshLibraryView();
            RefreshHistoryStatsView();
            ShowToast(AppStrings.T($"Restored {plCount} playlists from {latest.Name}", $"已从 {latest.Name} 恢复 {plCount} 个歌单"));
        }
        catch (Exception ex)
        {
            ShowToast($"Import failed: {ex.Message}", durationSec: 4.5);
        }
    }
}
