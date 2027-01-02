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
    private XmusicSyncClient? _syncClient;
    private AppSettings _settings = new();
    private AppSettings _settingsBaseline = new();
    private string _activeLibraryListId = PlaylistRepository.ListIdLove;
    private string _activeLibraryMode = "favorites"; // "favorites" | "local" | "playlists"
    private string _activeSettingsTab = "general"; // "general" | "dsp" | "sources" | "about"
    private string _activeStatsTab = "overview"; // "overview" | "recent"
    private int _statsTrendDays = 7; // 7 | 30
    private string? _selectedStatsArtist;
    private bool _isSyncingSettingsControls;
    private long _lastStatsTickMs;
    private string _lastTopArtistsSig = string.Empty;
    private string _lastTopTracksSig = string.Empty;
    private string _lastRecentTracksSig = string.Empty;

    private readonly ObservableCollection<TrackRowVm> _libraryRows = [];
    private readonly ObservableCollection<UserPlaylistRowVm> _userPlaylistRows = [];
    private readonly ObservableCollection<StatsTopTrackRowVm> _statsTopTrackRows = [];
    private readonly ObservableCollection<StatsRecentRowVm> _statsRecentRows = [];

    private void InitializeM2AStorageAndState()
    {
        LibraryTracksList.ItemsSource = _libraryRows;
        UserPlaylistsList.ItemsSource = _userPlaylistRows;
        StatsTopTracksList.ItemsSource = _statsTopTrackRows;
        StatsRecentList.ItemsSource = _statsRecentRows;
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetLabeledBy(SyncSourcesToggle, SyncSourcesLabel);

        try
        {
            _storage = new XmusicStorageEngine(Program.AppDataDir);
            _playlists = new PlaylistRepository(_storage);
            _stats = new ListeningStatsRepository(_storage);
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
                RefreshLibraryView();
                RefreshFavoriteButtonState();
            });
            _stats.StatsChanged += () => dispatcher.TryEnqueue(() => RefreshHistoryStatsView(force: false));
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
            RefreshLyricTranslationButtonState();
            AutoFailoverToggle.IsOn = _settings.AutoSwitchApiSource;
            SyncSourcesToggle.IsOn = _syncClient?.IsModuleEnabled(SyncModules.UserApis) == true;
            WasapiExclusiveToggle.IsOn = _settings.WinWasapiExclusive;
            _audio.SetOutputConfiguration(_settings.WinOutputDeviceId, _settings.WinWasapiExclusive);
            RefreshTitleBarAudioBadge();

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
        SettingsSectionSources.Visibility = _activeSettingsTab == "sources" ? Visibility.Visible : Visibility.Collapsed;
        SettingsSectionAbout.Visibility = _activeSettingsTab == "about" ? Visibility.Visible : Visibility.Collapsed;

        SetPillActive(SettingsTabGeneralBtn, _activeSettingsTab == "general");
        SetPillActive(SettingsTabDspBtn, _activeSettingsTab == "dsp");
        SetPillActive(SettingsTabSourcesBtn, _activeSettingsTab == "sources");
        SetPillActive(SettingsTabAboutBtn, _activeSettingsTab == "about");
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

    // MARK: - Library & History Navigation

    private void OnNavFavoritesClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavFavoritesBtn);
        _activeLibraryMode = "favorites";
        _activeLibraryListId = PlaylistRepository.ListIdLove;
        ShowPage(LibraryPage);
        RefreshLibraryView();
    }

    private void OnNavLocalMusicClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavLocalMusicBtn);
        _activeLibraryMode = "local";
        _activeLibraryListId = PlaylistRepository.ListIdLocal;
        ShowPage(LibraryPage);
        RefreshLibraryView();
    }

    private void OnNavMyPlaylistsClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavMyPlaylistsBtn);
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
        Visuals.Motion.AnimateJellyPill(NavHistoryBtn);
        ShowPage(HistoryStatsPage);
        RefreshHistoryStatsView(force: true);
    }

    private void RefreshLibraryView()
    {
        if (_playlists is null) return;

        bool isPlaylistsMode = _activeLibraryMode == "playlists";
        bool isLocalMode = _activeLibraryMode == "local";

        LibraryLocalBar.Visibility = isLocalMode ? Visibility.Visible : Visibility.Collapsed;
        LibraryCreatePlaylistBar.Visibility = isPlaylistsMode ? Visibility.Visible : Visibility.Collapsed;
        LibraryPlaylistsCol.Width = isPlaylistsMode ? new GridLength(GetLibraryPlaylistsColumnWidth()) : new GridLength(0);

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
            _libraryRows.Add(CreateTrackRowVm(i + 1, tracks[i]));
        }
        LibraryPageSubtitle.Text = AppStrings.T($"{tracks.Count} tracks", $"共 {tracks.Count} 首歌曲");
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
        var seed = XmusicThemeSeeds.Find(_settings.ThemeSeedId);
        bool isLight = RootGrid.ActualTheme == ElementTheme.Light;
        var accent = isLight
            ? Color.FromArgb(255, (byte)(seed.R * 0.84), (byte)(seed.G * 0.84), (byte)(seed.B * 0.84))
            : Color.FromArgb(255, seed.R, seed.G, seed.B);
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
        SyncAllTrackRowStates();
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
        ApplyThemeSeed(_settings.ThemeSeedId);
    }

    private void OnSelectThemeSeedClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string seedId)
        {
            _settings = _settings with { ThemeSeedId = seedId };
            ApplyThemeSeed(seedId);
            SaveAppSettings();
            var seed = XmusicThemeSeeds.Find(seedId);
            ShowToast(AppStrings.T($"Theme color: {seed.NameEn}", $"已切换主题色：{seed.NameZh}"));
        }
    }

    private void ApplyThemeSeed(string seedId)
    {
        var seed = XmusicThemeSeeds.Find(seedId);
        var color = Color.FromArgb(255, seed.R, seed.G, seed.B);
        var hoverLight = Color.FromArgb(255, (byte)Math.Min(255, seed.R + 18), (byte)Math.Min(255, seed.G + 18), (byte)Math.Min(255, seed.B + 18));
        var darkColor = Color.FromArgb(255, (byte)(seed.R * 0.85), (byte)(seed.G * 0.85), (byte)(seed.B * 0.85));
        var pressColor = Color.FromArgb(255, (byte)(seed.R * 0.72), (byte)(seed.G * 0.72), (byte)(seed.B * 0.72));
        var navPillLight = Color.FromArgb(0x22, seed.R, seed.G, seed.B);
        var navPillDark = Color.FromArgb(0x2E, seed.R, seed.G, seed.B);
        var coverLight = Color.FromArgb(0x1E, seed.R, seed.G, seed.B);
        var coverDark = Color.FromArgb(0x24, seed.R, seed.G, seed.B);
        var badgeLight = Color.FromArgb(0x22, seed.R, seed.G, seed.B);
        var badgeDark = Color.FromArgb(0x28, seed.R, seed.G, seed.B);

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
                UpdateDict(lightDict, darkColor, color, pressColor, navPillLight, coverLight, badgeLight);
            }
            if (res.ThemeDictionaries.TryGetValue("Default", out var darkObj) && darkObj is ResourceDictionary darkDict)
            {
                UpdateDict(darkDict, color, hoverLight, darkColor, navPillDark, coverDark, badgeDark);
            }
        }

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
            ApplyCoverOrSeedAtmosphere(CoverPaletteCalculator.FromSeed(new RgbByte(seed.R, seed.G, seed.B)));
        }

        PushDspParametersToAudio();
        if (HistoryStatsPage.Visibility == Visibility.Visible)
        {
            RefreshHistoryStatsView(force: true);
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
        NavSearchLabel.Text = AppStrings.T("Search", "搜索");
        NavSongListsLabel.Text = AppStrings.T("Song Lists", "歌单广场");
        NavLeaderboardsLabel.Text = AppStrings.T("Leaderboards", "排行榜");
        NavPrivateRadioLabel.Text = AppStrings.T("Private Radio", "私人电台");
        NavFavoritesLabel.Text = AppStrings.T("Favorites", "我喜欢的音乐");
        NavHistoryLabel.Text = AppStrings.T("History & Stats", "听歌足迹");
        NavLocalMusicLabel.Text = AppStrings.T("Local Music", "本地音乐");
        NavMyPlaylistsLabel.Text = AppStrings.T("My Playlists", "自建歌单");
        NavSettingsLabel.Text = AppStrings.T("Settings", "设置");

        // Search page (Songs + Song Lists + 6 platform labels + Quick Discover + Table Headers)
        SearchSubmitBtn.Content = AppStrings.T("Search", "搜索");
        SearchTypeSongsBtn.Content = AppStrings.T("Songs", "单曲");
        SearchTypeListsBtn.Content = AppStrings.T("Song Lists", "歌单");
        SearchSrcAllBtn.Content = PlatformSources.DisplayName("all", zh);
        SearchSrcWyBtn.Content = PlatformSources.DisplayName("wy", zh);
        SearchSrcKwBtn.Content = PlatformSources.DisplayName("kw", zh);
        SearchSrcTxBtn.Content = PlatformSources.DisplayName("tx", zh);
        SearchSrcKgBtn.Content = PlatformSources.DisplayName("kg", zh);
        SearchSrcMgBtn.Content = PlatformSources.DisplayName("mg", zh);
        DiscoverWelcomeTitle.Text = AppStrings.T("Discover Music", "发现好音乐");
        DiscoverWelcomeSubtitle.Text = AppStrings.T(
            "Search across five platforms or explore curated playlists, charts, and personalized radio.",
            "跨五平台搜索海量曲库，或探索精选歌单、实时榜单与私人电台。"
        );
        QuickCardSongListsTitle.Text = AppStrings.T("Song Lists", "歌单广场");
        QuickCardSongListsDesc.Text = AppStrings.T("Browse trending tags & curated mixes", "按流派分类浏览热门与精选歌单");
        QuickCardBoardsTitle.Text = AppStrings.T("Leaderboards", "排行榜");
        QuickCardBoardsDesc.Text = AppStrings.T("Daily top charts across platforms", "同步各大平台每日热歌与新歌榜");
        QuickCardRadioTitle.Text = AppStrings.T("Private Radio", "私人电台");
        QuickCardRadioDesc.Text = AppStrings.T("Personalized on-device taste station", "基于本地听歌画像为你专属推荐");
        QuickSearchHeader.Text = AppStrings.T("Popular Searches", "热门搜索");
        SearchColTitleLabel.Text = AppStrings.T("Title", "歌曲");
        SearchColArtistLabel.Text = AppStrings.T("Artist", "歌手");
        SearchColAlbumLabel.Text = AppStrings.T("Album", "专辑");
        SearchColTimeLabel.Text = AppStrings.T("Time", "时长");
        UpdateSearchPlaceholderAndVisibility();
        RefreshSearchStatusBanner();

        // Song Lists page
        SongListBackBtn.Content = AppStrings.T("← Back", "← 返回");
        SongListPlayAllBtn.Content = AppStrings.T("Play All", "播放全部");
        SongListImportLocalBtn.Content = AppStrings.T("Save as Playlist", "收藏到自建歌单");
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

        // Private Radio page
        RadioPageTitle.Text = AppStrings.T("Private Radio", "私人电台");
        if (_radioRows.Count == 0)
        {
            RadioPageSubtitle.Text = AppStrings.T("Personalized on-device radio tuned to your taste", "基于本地口味画像为你生成的专属电台");
        }
        else
        {
            RadioPageSubtitle.Text = AppStrings.T($"{_radioRows.Count} personalized recommendations ready", $"已为你生成 {_radioRows.Count} 首私人电台推荐");
        }
        RadioRefreshBtn.Content = AppStrings.T("Refresh Radio", "换一批");
        RadioDislikeBtn.Content = AppStrings.T("Dislike & Skip", "不喜欢并切歌");
        RadioGenreMandopopBtn.Content = AppStrings.T("Mandopop", "华语流行");
        RadioGenreWesternBtn.Content = AppStrings.T("Western", "欧美流行");
        RadioGenreRockBtn.Content = AppStrings.T("Rock", "摇滚");
        RadioGenreFolkBtn.Content = AppStrings.T("Folk", "民谣");
        RadioGenreAcgBtn.Content = "ACG";
        RadioGenreChillBtn.Content = AppStrings.T("Chill", "轻音乐");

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

        // Library & History pages
        LibraryPlayAllBtn.Content = AppStrings.T("Play All", "播放全部");
        DeletePlaylistBtn.Content = AppStrings.T("Delete Playlist", "删除歌单");
        CreatePlaylistBtn.Content = AppStrings.T("Create Playlist", "新建歌单");
        ScanLocalFolderBtn.Content = AppStrings.T("Scan Folder", "扫描目录");
        LocalFolderPathBox.PlaceholderText = AppStrings.T("Paste local music folder path or drag & drop audio files anywhere…", "粘贴本地音乐文件夹路径，或直接拖入音频文件…");
        NewPlaylistNameBox.PlaceholderText = AppStrings.T("New playlist name…", "输入新建歌单名称…");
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

        // Settings page & Segmented Tabs
        SettingsPageTitle.Text = AppStrings.T("Settings", "设置");
        SettingsTabGeneralBtn.Content = AppStrings.T("General & UI", "外观与桌面");
        SettingsTabDspBtn.Content = AppStrings.T("Audio & EQ", "音频与均衡器");
        SettingsTabSourcesBtn.Content = AppStrings.T("Sources & Sync", "音源与云同步");
        SettingsTabAboutLabel.Text = AppStrings.T("Updates & About", "更新与关于");
        AppearanceCardTitle.Text = AppStrings.T("Appearance & Language", "外观与语言");
        DynamicCoverColorRowLabel.Text = AppStrings.T(
            "Adapt fluid glow & Now Playing palette to album cover",
            "随当前播放专辑封面动态提取流光与氛围配色"
        );
        LanguageRowLabel.Text = AppStrings.T("Language", "界面语言");
        ThemeModeRowLabel.Text = AppStrings.T("Theme Mode", "主题模式");
        ThemeSeedRowLabel.Text = AppStrings.T("Brand Theme Color", "品牌主题色");
        ThemeSystemBtn.Content = AppStrings.T("System", "跟随系统");
        ThemeLightBtn.Content = AppStrings.T("Light", "浅色");
        ThemeDarkBtn.Content = AppStrings.T("Dark", "深色");

        CustomSourceCardTitle.Text = AppStrings.T("Custom Music Source (QuickJS-NG)", "自定义音源（QuickJS-NG）");
        CustomSourceUrlBox.PlaceholderText = AppStrings.T("Paste custom source script URL (https://…)", "粘贴自定义音源脚本 URL（https://…）");
        LoadCustomSourceBtn.Content = AppStrings.T("Load Source", "加载音源");
        AutoFailoverRowLabel.Text = AppStrings.T("Auto-failover across backup sources & quality tiers", "自动故障切换备用音源与音质降级");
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

        CloudSyncCardTitle.Text = AppStrings.T("Cloud Sync & Backup (6 Modules)", "6 模块双向云同步与备份");
        SyncSourcesLabel.Text = AppStrings.T("Sync custom source scripts and subscription URLs with trusted devices", "与受信任的设备同步自定义音源脚本和订阅链接");
        SyncServerUrlBox.PlaceholderText = AppStrings.T("https://sync.example.com", "同步服务器地址（https://…）");
        SyncSecretBox.PlaceholderText = AppStrings.T("Pair code / key", "配对密钥 / 口令");
        SyncDeviceNameBox.PlaceholderText = AppStrings.T("Device name", "设备名称");
        SyncPairBtn.Content = AppStrings.T("Pair & Sync", "配对并同步");
        SyncNowBtn.Content = AppStrings.T("Sync Now", "立即同步");
        SyncUnpairBtn.Content = AppStrings.T("Unpair", "解除配对");
        ExportBackupBtn.Content = AppStrings.T("Export Backup", "导出备份");
        ImportBackupBtn.Content = AppStrings.T("Import Latest Backup", "导入最新备份");
        if (_syncClient is not null) RefreshSyncUi(_syncClient.Snapshot);

        DesktopIntegrationTitle.Text = AppStrings.T("Desktop Integration & Hotkeys", "桌面集成与全局热键");
        DesktopLyricsRowLabel.Text = AppStrings.T("Desktop Floating Lyrics (Always-on-top)", "桌面悬浮歌词（始终置顶）");
        DesktopLyricsLockRowLabel.Text = AppStrings.T("Lock Desktop Lyrics (Click-through)", "锁定桌面歌词（鼠标穿透）");
        MinimizeToTrayRowLabel.Text = AppStrings.T("Minimize to System Tray when closing window", "关闭窗口时最小化到系统托盘");
        GlobalHotkeysRowLabel.Text = AppStrings.T("Global Hotkeys (Ctrl+Alt+Space / ← / → / L)", "全局媒体快捷键 (Ctrl+Alt+Space / ← / → / L)");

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
            AutoFailoverToggle,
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

        var seed = XmusicThemeSeeds.Find(_settings.ThemeSeedId);
        bool isLight = RootGrid.ActualTheme == ElementTheme.Light;
        var accent = isLight
            ? Color.FromArgb(255, (byte)(seed.R * 0.84), (byte)(seed.G * 0.84), (byte)(seed.B * 0.84))
            : Color.FromArgb(255, seed.R, seed.G, seed.B);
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
