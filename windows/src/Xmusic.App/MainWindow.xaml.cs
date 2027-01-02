using System.Collections.ObjectModel;
using System.Numerics;
using Microsoft.UI.Composition.SystemBackdrops;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Hosting;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.Foundation;
using Windows.System;
using Windows.UI;
using Xmusic.App.Localization;
using Xmusic.App.Models;
using Xmusic.App.Playback;
using Xmusic.App.Update;
using Xmusic.App.Visuals;
using Xmusic.Core.Lyric;
using Xmusic.Core.Models;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Playback;

namespace Xmusic.App;

public sealed partial class MainWindow : Window
{
    private readonly MusicSdkService _sdk = new();
    private readonly WasapiAudioBackend _audio;
    private readonly SmtcController? _smtc;
    private readonly PlaybackQueuePlanner _planner = new();
    private readonly VelopackUpdateController _updater = new();
    private readonly DispatcherTimer _tickTimer = new() { Interval = TimeSpan.FromMilliseconds(33) };
    private readonly float[] _spectrumBuf = new float[AudioSpectrumAnalyzer.BandCount];
    private readonly CancellationTokenSource _lifetimeCts = new();
    private long _lastUiHeartbeatMs = Environment.TickCount64;
    private volatile string _lastUiPhase = "Startup";
    private int _lastDisplayedSec = -1;
    private int _lastDisplayedDurSec = -1;
    private int _nowPlayingAnimGen;

    private readonly ObservableCollection<TrackRowVm> _searchRows = [];
    private readonly ObservableCollection<SongListCardVm> _searchSongListCards = [];
    private readonly ObservableCollection<SongListCardVm> _songListCards = [];
    private readonly ObservableCollection<TrackRowVm> _songListDetailRows = [];
    private readonly ObservableCollection<LeaderboardRowVm> _leaderboardRows = [];
    private readonly ObservableCollection<TrackRowVm> _leaderboardTrackRows = [];
    private readonly ObservableCollection<TrackRowVm> _queueRows = [];
    private readonly ObservableCollection<LyricLineVm> _lyricRows = [];

    private readonly Dictionary<string, (IReadOnlyList<SongListTag> Hot, IReadOnlyList<SongListTagGroup> Groups)> _songListTagsCache = new(StringComparer.OrdinalIgnoreCase);

    private List<MusicTrack> _queue = [];
    private readonly PlaybackSession _playback = new();
    private MusicTrack? _currentTrack => _playback.Track;
    private ParsedLyrics _parsedLyrics = ParsedLyrics.Empty;
    private int _activeLyricIdx = -1;
    private PlayMode _playMode = PlayMode.ListLoop;
    private string _searchMode = "songs"; // "songs" | "songlists"
    private string _searchSource = "all";
    private string _songListSource = "wy";
    private string _songListSort = "hot"; // "hot" | "new"
    private string _songListTagId = string.Empty;
    private string _songListTagName = string.Empty;
    private bool _songListOpenedFromSearch;
    private string _leaderboardSource = "wy";
    private int _lastSearchCount = -1;
    private string _lastSearchModeLabel = "songs";
    private bool _isPlaying;
    private bool _isNowPlayingOpen;
    private bool _isSyncingUpdateControls;
    private CancellationTokenSource? _toastCts;
    private string? _loadedSourceName;
    private Style? _accentButtonStyle;
    private Style? _defaultButtonStyle;
    private Style? _navActiveStyle;
    private Style? _navIdleStyle;

    private Style? ResolveAccentButtonStyle() =>
        _accentButtonStyle
        ??= (RootGrid.Resources.TryGetValue("ActiveChipBtnStyle", out var s) ? s as Style : null)
        ?? SearchSubmitBtn.Style;

    private Style? ResolveDefaultButtonStyle() =>
        _defaultButtonStyle
        ??= (RootGrid.Resources.TryGetValue("SoftChipBtnStyle", out var s) ? s as Style : null);

    private void SetPillActive(Button btn, bool active)
    {
        btn.Style = active ? ResolveAccentButtonStyle() : ResolveDefaultButtonStyle();
    }

    private void UpdateActiveSidebarNav(UIElement activePage)
    {
        _navActiveStyle ??= RootGrid.Resources.TryGetValue("SidebarNavActiveBtnStyle", out var a) ? a as Style : null;
        _navIdleStyle ??= RootGrid.Resources.TryGetValue("SidebarNavBtnStyle", out var i) ? i as Style : null;
        if (_navActiveStyle is null || _navIdleStyle is null) return;

        Button activeBtn = NavSearchBtn;
        if (activePage == SongListsPage) activeBtn = NavSongListsBtn;
        else if (activePage == LeaderboardsPage) activeBtn = NavLeaderboardsBtn;
        else if (activePage == PrivateRadioPage) activeBtn = NavPrivateRadioBtn;
        else if (activePage == HistoryStatsPage) activeBtn = NavHistoryBtn;
        else if (activePage == SettingsPage) activeBtn = SettingsBtn;
        else if (activePage == LibraryPage)
        {
            activeBtn = _activeLibraryMode switch
            {
                "local" => NavLocalMusicBtn,
                "playlists" => NavMyPlaylistsBtn,
                _ => NavFavoritesBtn,
            };
        }

        Button[] allNav =
        [
            NavSearchBtn, NavSongListsBtn, NavLeaderboardsBtn, NavPrivateRadioBtn,
            NavFavoritesBtn, NavHistoryBtn, NavLocalMusicBtn, NavMyPlaylistsBtn, SettingsBtn,
        ];
        foreach (var btn in allNav)
        {
            btn.Style = btn == activeBtn ? _navActiveStyle : _navIdleStyle;
        }
    }

    public MainWindow()
    {
        string cacheDir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Xmusic",
            "AudioCache"
        );
        _audio = new WasapiAudioBackend(cacheDir);
        try { _smtc = new SmtcController(); }
        catch (Exception ex) { Program.LogCrash("SmtcController.ctor", ex); }

        InitializeComponent();
        ExtendsContentIntoTitleBar = true;
        TrySetWindowIconAndLogo();
        TrySetMicaBackdrop();

        SearchResultsList.ItemsSource = _searchRows;
        SearchSongListsGrid.ItemsSource = _searchSongListCards;
        SongListsGrid.ItemsSource = _songListCards;
        SongListDetailTracks.ItemsSource = _songListDetailRows;
        LeaderboardList.ItemsSource = _leaderboardRows;
        LeaderboardTracksList.ItemsSource = _leaderboardTrackRows;
        QueueListView.ItemsSource = _queueRows;
        LyricListView.ItemsSource = _lyricRows;

        DockProgressBar.ScaleMultiplier = 1.0f;
        NowPlayingProgressBar.ScaleMultiplier = 1.45f;
        NowPlayingProgressBar.AccentColor = Color.FromArgb(255, 255, 255, 255);
        NowPlayingProgressBar.TrackColor = Color.FromArgb(64, 255, 255, 255);
        ApplyThemeAwareProgressColors();
        RootGrid.ActualThemeChanged += (_, _) =>
        {
            ApplyThemeAwareProgressColors();
            UpdateTitleBarCaptionColors(_isNowPlayingOpen || RootGrid.ActualTheme == ElementTheme.Dark);
            ApplyThemeSeed(_settings.ThemeSeedId);
        };
        DockProgressBar.SeekRequested += OnSeekProgress01;
        NowPlayingProgressBar.SeekRequested += OnSeekProgress01;

        Motion.AttachBouncyPress(DockCoverButton, 0.90f);
        Motion.AttachBouncyPress(PlayPauseBtn, 0.86f);
        Motion.AttachBouncyPress(NpPlayPauseBtn, 0.88f);
        Motion.AttachBouncyPress(PrevBtn, 0.88f);
        Motion.AttachBouncyPress(NextBtn, 0.88f);
        Motion.AttachBouncyPress(CloseNowPlayingBtn, 0.92f);
        Motion.AttachBouncyPress(UpdatePrimaryBtn, 0.92f);
        Motion.AttachBouncyPress(SidebarUpdatePill, 0.92f);

        var dispatcher = DispatcherQueue;
        _audio.PlaybackStateChanged += (request, playing) => dispatcher.TryEnqueue(() =>
        {
            if (!_playback.IsCurrent(request)) return;
            if (playing && _playback.TryStart(request) && _currentTrack is { } track)
            {
                try { _playlists?.RecordRecentPlay(track); }
                catch (Exception ex) { Program.LogCrash("RecordRecentPlay", ex); }
                _stats?.OnTrackSessionStarted(track.Id);
            }
            OnPlaybackStateChanged(playing);
        });
        _audio.TrackEnded += request => dispatcher.TryEnqueue(() =>
        {
            if (_playback.TryEnd(request)) PlayNextAuto();
        });
        _audio.PlaybackError += (request, err) => dispatcher.TryEnqueue(() =>
        {
            if (!_playback.IsCurrent(request)) return;
            OnPlaybackStateChanged(false);
            Program.LogCrash("PlaybackError", new InvalidOperationException(err));
            ShowToast(AppStrings.T($"Playback error: {err}", $"播放出错：{err}"), durationSec: 4.5);
        });

        if (_smtc is not null)
        {
            _smtc.PlayRequested += () => DispatcherQueue.TryEnqueue(() => _audio.Resume());
            _smtc.PauseRequested += () => DispatcherQueue.TryEnqueue(() => _audio.Pause());
            _smtc.NextRequested += () => DispatcherQueue.TryEnqueue(() => PlayNextManual());
            _smtc.PreviousRequested += () => DispatcherQueue.TryEnqueue(PlayPrevious);
        }

        _updater.StateChanged += () => dispatcher.TryEnqueue(RefreshUpdateUi);
        _tickTimer.Tick += OnProgressTick;

        Closed += (_, _) =>
        {
            Program.LogInfo("App", "MainWindow closing");
            SaveWindowBoundsOnClose();
            _lifetimeCts.Cancel();
            _playback.Dispose();
            _tickTimer.Stop();
            _updater.QueueInstallOnQuitIfReady();
            _audio.Dispose();
            _smtc?.Dispose();
            _sdk.Dispose();
            DisposeM3DesktopSoul();
            DisposeM2AResources();
        };

        InitializeM2AStorageAndState();
        InitializeM2BFeatures();
        InitializeM3DesktopSoul();
        InitSdkStatus();
        RefreshSearchPillStyles();
        RefreshSongListPillStyles();
        RefreshLeaderboardPillStyles();
        RefreshMotionTelemetry();
        RefreshEffectButtons();
        RefreshUpdateUi();
        StartUiStallWatchdog();
        _updater.StartBackgroundCheckIfNeeded();
        _ = RunSourceOperationAsync(LoadSavedCustomSourceIfPresentAsync);
        _syncClient?.StartIfPaired();
        Program.LogInfo("App", $"MainWindow initialized (v{_updater.CurrentVersion}, sdk={_sdk.CoreVersion})");
    }

    private void StartUiStallWatchdog()
    {
        Volatile.Write(ref _lastUiHeartbeatMs, Environment.TickCount64);
        var dq = DispatcherQueue;
        var ct = _lifetimeCts.Token;

        var thread = new Thread(() =>
        {
            int consecutiveStalls = 0;
            while (!ct.IsCancellationRequested)
            {
                try
                {
                    // Enqueue heartbeat ping BEFORE sleeping so the UI thread has the full 1500ms window to respond.
                    dq.TryEnqueue(() => Volatile.Write(ref _lastUiHeartbeatMs, Environment.TickCount64));
                    if (ct.WaitHandle.WaitOne(1500)) break;

                    long gapMs = Environment.TickCount64 - Volatile.Read(ref _lastUiHeartbeatMs);
                    if (gapMs >= 4500)
                    {
                        consecutiveStalls++;
                        if (consecutiveStalls <= 3 || consecutiveStalls % 4 == 0)
                        {
                            long wsMb = Environment.WorkingSet / (1024 * 1024);
                            long gcMb = GC.GetTotalMemory(false) / (1024 * 1024);
                            Program.LogInfo(
                                "UI-STALL",
                                $"UI unresponsive for {gapMs}ms | phase={_lastUiPhase} | playing={_isPlaying} | pos={_audio.PositionSeconds:F1}/{_audio.DurationSeconds:F1}s | nowPlaying={_isNowPlayingOpen} | effect={DockProgressBar.Effect} | mem={wsMb}MB (gc={gcMb}MB)"
                            );
                        }
                    }
                    else if (consecutiveStalls > 0)
                    {
                        Program.LogInfo("UI-STALL", $"UI recovered after {consecutiveStalls} stalled checks");
                        consecutiveStalls = 0;
                    }
                }
                catch
                {
                    // Never crash watchdog thread
                }
            }
        })
        {
            IsBackground = true,
            Name = "XmusicUiWatchdog",
        };
        thread.Start();
    }

    private void TrySetWindowIconAndLogo()
    {
        try
        {
            string icoPath = Path.Combine(AppContext.BaseDirectory, "Assets", "Xmusic.ico");
            if (File.Exists(icoPath))
            {
                AppWindow?.SetIcon(icoPath);
            }

            string pngPath = Path.Combine(AppContext.BaseDirectory, "Assets", "XmusicLogo.png");
            if (File.Exists(pngPath))
            {
                SidebarLogoImage.Source = new BitmapImage(new Uri(pngPath));
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.TrySetWindowIconAndLogo", ex);
        }
    }

    private void ApplyThemeAwareProgressColors()
    {
        bool isLight = RootGrid.ActualTheme == ElementTheme.Light;
        DockProgressBar.TrackColor = isLight
            ? Color.FromArgb(46, 0, 0, 0)
            : Color.FromArgb(56, 255, 255, 255);
        DockProgressBar.AccentColor = isLight
            ? Color.FromArgb(255, 0x3E, 0x9C, 0x6B)
            : Color.FromArgb(255, 0x4D, 0xAF, 0x7C);
        DockProgressBar.ForceRedraw();
    }

    private void UpdateTitleBarCaptionColors(bool darkOverlay)
    {
        try
        {
            var tb = AppWindow?.TitleBar;
            if (tb is null) return;
            if (darkOverlay)
            {
                tb.ButtonForegroundColor = Color.FromArgb(255, 245, 248, 246);
                tb.ButtonHoverForegroundColor = Color.FromArgb(255, 255, 255, 255);
                tb.ButtonHoverBackgroundColor = Color.FromArgb(40, 255, 255, 255);
                tb.ButtonPressedForegroundColor = Color.FromArgb(255, 255, 255, 255);
                tb.ButtonPressedBackgroundColor = Color.FromArgb(64, 255, 255, 255);
                tb.ButtonInactiveForegroundColor = Color.FromArgb(160, 245, 248, 246);
            }
            else
            {
                tb.ButtonForegroundColor = null;
                tb.ButtonHoverForegroundColor = null;
                tb.ButtonHoverBackgroundColor = null;
                tb.ButtonPressedForegroundColor = null;
                tb.ButtonPressedBackgroundColor = null;
                tb.ButtonInactiveForegroundColor = null;
            }
        }
        catch
        {
            // Ignore if custom title bar colors are unsupported on host OS
        }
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

    private void InitSdkStatus()
    {
        if (_sdk.IsAvailable)
        {
            SdkStatusText.Text = AppStrings.T(
                $"xmusic-sdk v{_sdk.CoreVersion} ready (wasmi + QuickJS-NG)",
                $"xmusic-sdk v{_sdk.CoreVersion} 已就绪（wasmi + QuickJS-NG）"
            );
        }
        else
        {
            SdkStatusText.Text = AppStrings.T(
                $"xmusic-sdk unavailable: {_sdk.InitError ?? "DLL missing"}",
                $"xmusic-sdk 不可用：{_sdk.InitError ?? "缺少 DLL"}"
            );
        }
    }

    // MARK: - Navigation

    private void ShowPage(UIElement activePage)
    {
        SearchPage.Visibility = activePage == SearchPage ? Visibility.Visible : Visibility.Collapsed;
        SongListsPage.Visibility = activePage == SongListsPage ? Visibility.Visible : Visibility.Collapsed;
        LeaderboardsPage.Visibility = activePage == LeaderboardsPage ? Visibility.Visible : Visibility.Collapsed;
        PrivateRadioPage.Visibility = activePage == PrivateRadioPage ? Visibility.Visible : Visibility.Collapsed;
        LibraryPage.Visibility = activePage == LibraryPage ? Visibility.Visible : Visibility.Collapsed;
        HistoryStatsPage.Visibility = activePage == HistoryStatsPage ? Visibility.Visible : Visibility.Collapsed;
        SettingsPage.Visibility = activePage == SettingsPage ? Visibility.Visible : Visibility.Collapsed;
        UpdateActiveSidebarNav(activePage);
        Motion.AnimateEntranceGate(activePage);
    }

    private void OnNavSearchClick(object sender, RoutedEventArgs e)
    {
        Motion.AnimateJellyPill(NavSearchBtn);
        ShowPage(SearchPage);
    }

    private async void OnNavSongListsClick(object sender, RoutedEventArgs e)
    {
        Motion.AnimateJellyPill(NavSongListsBtn);
        ShowPage(SongListsPage);
        if (_songListCards.Count == 0)
        {
            await LoadSongListsAndTagsAsync(_songListSource);
        }
    }

    private async void OnNavLeaderboardsClick(object sender, RoutedEventArgs e)
    {
        Motion.AnimateJellyPill(NavLeaderboardsBtn);
        ShowPage(LeaderboardsPage);
        if (_leaderboardRows.Count == 0)
        {
            await LoadLeaderboardsAsync(_leaderboardSource);
        }
    }

    private void OnNavSettingsClick(object sender, RoutedEventArgs e)
    {
        if (_isNowPlayingOpen) OnToggleNowPlayingClick(sender, e);
        ShowPage(SettingsPage);
    }

    private void OnRootKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == VirtualKey.K && Microsoft.UI.Input.InputKeyboardSource.GetKeyStateForCurrentThread(VirtualKey.Control).HasFlag(Windows.UI.Core.CoreVirtualKeyStates.Down))
        {
            if (CommandPaletteOverlay.Visibility == Visibility.Visible) CloseCommandPalette();
            else OpenCommandPalette();
            e.Handled = true;
            return;
        }
        if (e.Key == VirtualKey.Escape)
        {
            if (CommandPaletteOverlay.Visibility == Visibility.Visible)
            {
                CloseCommandPalette();
                e.Handled = true;
            }
            else if (_isNowPlayingOpen)
            {
                OnToggleNowPlayingClick(this, new RoutedEventArgs());
                e.Handled = true;
            }
            else if (CommentsCard.Visibility == Visibility.Visible)
            {
                CommentsCard.Visibility = Visibility.Collapsed;
                e.Handled = true;
            }
            else if (QueueCard.Visibility == Visibility.Visible)
            {
                QueueCard.Visibility = Visibility.Collapsed;
                e.Handled = true;
            }
        }
        else if (e.Key == VirtualKey.Space && e.OriginalSource is not TextBox)
        {
            _audio.TogglePlayPause();
            e.Handled = true;
        }
    }

    // MARK: - Search (Songs + Song Lists)

    private void OnSearchBoxKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == VirtualKey.Enter)
        {
            _ = PerformSearchAsync();
            e.Handled = true;
        }
    }

    private void OnSearchSubmitClick(object sender, RoutedEventArgs e) => _ = PerformSearchAsync();

    private void OnQuickSearchChipClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string kw && !string.IsNullOrWhiteSpace(kw))
        {
            SearchInputBox.Text = kw;
            _ = PerformSearchAsync();
        }
    }

    private void OnSearchTypeClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string mode && mode != _searchMode)
        {
            _searchMode = mode;
            RefreshSearchPillStyles();
            UpdateSearchPlaceholderAndVisibility();
            if (!string.IsNullOrWhiteSpace(SearchInputBox.Text))
            {
                _ = PerformSearchAsync();
            }
        }
    }

    private void OnSearchSourceClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string src)
        {
            _searchSource = src;
            RefreshSearchPillStyles();
            if (!string.IsNullOrWhiteSpace(SearchInputBox.Text))
            {
                _ = PerformSearchAsync();
            }
        }
    }

    private void RefreshSearchPillStyles()
    {
        SetPillActive(SearchTypeSongsBtn, _searchMode == "songs");
        SetPillActive(SearchTypeListsBtn, _searchMode == "songlists");

        SetPillActive(SearchSrcAllBtn, _searchSource == "all");
        SetPillActive(SearchSrcWyBtn, _searchSource == "wy");
        SetPillActive(SearchSrcKwBtn, _searchSource == "kw");
        SetPillActive(SearchSrcTxBtn, _searchSource == "tx");
        SetPillActive(SearchSrcKgBtn, _searchSource == "kg");
        SetPillActive(SearchSrcMgBtn, _searchSource == "mg");
    }

    private void UpdateSearchPlaceholderAndVisibility()
    {
        bool isLists = _searchMode == "songlists";
        bool hasSongs = _searchRows.Count > 0;
        bool hasLists = _searchSongListCards.Count > 0;
        bool showEmpty = isLists ? !hasLists : !hasSongs;
        if (SearchSpinner.IsActive) showEmpty = false;

        SearchEmptyState.Visibility = showEmpty ? Visibility.Visible : Visibility.Collapsed;
        SearchColumnHeader.Visibility = (!isLists && hasSongs) ? Visibility.Visible : Visibility.Collapsed;
        SearchResultsList.Visibility = (!isLists && hasSongs) ? Visibility.Visible : Visibility.Collapsed;
        SearchSongListsGrid.Visibility = (isLists && hasLists) ? Visibility.Visible : Visibility.Collapsed;
        SearchInputBox.PlaceholderText = isLists
            ? AppStrings.T("Search song lists across 5 platforms…", "跨五平台搜索歌单…")
            : AppStrings.T("Search songs, artists, albums across 5 platforms…", "跨五平台搜索歌曲、歌手、专辑…");
    }

    private void RefreshSearchStatusBanner()
    {
        if (_lastSearchCount < 0) return;
        string plat = PlatformSources.DisplayName(_searchSource, AppStrings.IsChinese);
        SearchStatusBanner.Text = _lastSearchModeLabel == "songlists"
            ? AppStrings.T($"Found {_lastSearchCount} song lists ({plat})", $"找到 {_lastSearchCount} 个歌单（{plat}）")
            : AppStrings.T($"Found {_lastSearchCount} tracks ({plat})", $"找到 {_lastSearchCount} 首歌曲（{plat}）");
    }

    private async Task PerformSearchAsync()
    {
        string kw = SearchInputBox.Text.Trim();
        if (kw.Length == 0) return;

        SearchSpinner.IsActive = true;
        SearchSpinner.Visibility = Visibility.Visible;
        SearchStatusBanner.Visibility = Visibility.Collapsed;
        UpdateSearchPlaceholderAndVisibility();

        try
        {
            if (_searchMode == "songlists")
            {
                var result = await _sdk.SearchSongListsAsync(_searchSource, kw, page: 1, limit: 24);
                _searchSongListCards.Clear();
                foreach (var item in result.List)
                {
                    _searchSongListCards.Add(new SongListCardVm(item));
                }
                _lastSearchCount = result.List.Count;
                _lastSearchModeLabel = "songlists";
            }
            else
            {
                var result = await _sdk.SearchMusicAsync(_searchSource, kw, page: 1, limit: 35);
                _searchRows.Clear();
                for (int i = 0; i < result.List.Count; i++)
                {
                    _searchRows.Add(new TrackRowVm(i + 1, result.List[i]));
                }
                _lastSearchCount = result.List.Count;
                _lastSearchModeLabel = "songs";
            }
            RefreshSearchStatusBanner();
            SearchStatusBanner.Visibility = Visibility.Visible;
            UpdateSearchPlaceholderAndVisibility();
        }
        catch (Exception ex)
        {
            _lastSearchCount = -1;
            SearchStatusBanner.Text = AppStrings.T($"Search failed: {ex.Message}", $"搜索失败：{ex.Message}");
            SearchStatusBanner.Visibility = Visibility.Visible;
        }
        finally
        {
            SearchSpinner.IsActive = false;
            SearchSpinner.Visibility = Visibility.Collapsed;
            UpdateSearchPlaceholderAndVisibility();
        }
    }

    private void OnSearchTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is TrackRowVm row)
        {
            SetQueueAndPlay(_searchRows.Select(r => r.Track).ToList(), row.Track);
        }
    }

    private async void OnSearchSongListCardClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is not SongListCardVm card) return;
        await OpenSongListDetailAsync(card.Item, fromSearch: true);
    }

    // MARK: - Song Lists (Platforms + Hot/New Sort + Category Tags)

    private void OnSongListSourceClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string src)
        {
            _songListSource = src;
            _songListTagId = string.Empty;
            _songListTagName = string.Empty;
            RefreshSongListPillStyles();
            _ = LoadSongListsAndTagsAsync(src);
        }
    }

    private void OnSongListSortClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string sort && sort != _songListSort)
        {
            _songListSort = sort;
            RefreshSongListPillStyles();
            _ = LoadSongListsAsync(_songListSource);
        }
    }

    private void RefreshSongListPillStyles()
    {
        SetPillActive(SlSrcWyBtn, _songListSource == "wy");
        SetPillActive(SlSrcKwBtn, _songListSource == "kw");
        SetPillActive(SlSrcTxBtn, _songListSource == "tx");
        SetPillActive(SlSrcKgBtn, _songListSource == "kg");
        SetPillActive(SlSrcMgBtn, _songListSource == "mg");
        SetPillActive(SlSortHotBtn, _songListSort == "hot");
        SetPillActive(SlSortNewBtn, _songListSort == "new");
    }

    private void UpdateSongListsHeaderText()
    {
        if (SongListBackBtn.Visibility == Visibility.Visible) return;
        string baseTitle = AppStrings.T("Song Lists", "歌单广场");
        string plat = PlatformSources.DisplayName(_songListSource, AppStrings.IsChinese);
        string tagSuffix = string.IsNullOrWhiteSpace(_songListTagName) ? string.Empty : $" · {_songListTagName}";
        SongListsHeader.Text = $"{baseTitle} · {plat}{tagSuffix}";
    }

    private async Task LoadSongListsAndTagsAsync(string source)
    {
        RefreshSongListPillStyles();
        var tagsTask = LoadSongListTagsAsync(source);
        var listsTask = LoadSongListsAsync(source);
        await Task.WhenAll(tagsTask, listsTask);
    }

    private async Task LoadSongListTagsAsync(string source)
    {
        try
        {
            if (!_songListTagsCache.TryGetValue(source, out var cached))
            {
                cached = await _sdk.GetSongListTagsAsync(source);
                _songListTagsCache[source] = cached;
            }
            if (_songListSource != source) return;
            RebuildSongListTagPills(cached.Hot, cached.Groups);
        }
        catch (Exception ex)
        {
            Program.LogInfo("SongLists", $"Tags load failed for {source}: {ex.Message}");
            RebuildSongListTagPills([], []);
        }
    }

    private void RebuildSongListTagPills(IReadOnlyList<SongListTag> hotTags, IReadOnlyList<SongListTagGroup> groups)
    {
        var accent = ResolveAccentButtonStyle();
        var normal = ResolveDefaultButtonStyle();

        SongListHotTagsPanel.Children.Clear();
        var allBtn = new Button
        {
            Content = AppStrings.T("All", "全部"),
            CornerRadius = new CornerRadius(12),
            Padding = new Thickness(10, 4, 10, 4),
            FontSize = 12,
            Style = string.IsNullOrEmpty(_songListTagId) ? accent : normal,
        };
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetAutomationId(allBtn, "SongListTagAllBtn");
        allBtn.Click += (_, _) => SelectSongListTag(string.Empty, string.Empty);
        SongListHotTagsPanel.Children.Add(allBtn);

        int tagIdx = 0;
        foreach (var tag in hotTags.Take(16))
        {
            var captured = tag;
            var btn = new Button
            {
                Content = captured.Name,
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(10, 4, 10, 4),
                FontSize = 12,
                Style = string.Equals(_songListTagId, captured.Id, StringComparison.Ordinal) ? accent : normal,
            };
            if (tagIdx == 0)
            {
                Microsoft.UI.Xaml.Automation.AutomationProperties.SetAutomationId(btn, "SongListFirstHotTagBtn");
            }
            tagIdx++;
            btn.Click += (_, _) => SelectSongListTag(captured.Id, captured.Name);
            SongListHotTagsPanel.Children.Add(btn);
        }

        SongListAllGroupsPanel.Children.Clear();
        if (groups.Count == 0)
        {
            SongListAllGroupsPanel.Children.Add(new TextBlock
            {
                Text = AppStrings.T("No categories available for this platform.", "当前平台暂无更多分类。"),
                FontSize = 12,
                Opacity = 0.7,
            });
            return;
        }

        foreach (var group in groups)
        {
            var groupPanel = new StackPanel { Spacing = 6 };
            groupPanel.Children.Add(new TextBlock
            {
                Text = group.Name,
                FontSize = 12.5,
                FontWeight = Microsoft.UI.Text.FontWeights.SemiBold,
                Opacity = 0.82,
            });

            // Lay out category pills in clean 5-item horizontal rows (zero external layout dependency)
            for (int i = 0; i < group.List.Count; i += 5)
            {
                var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
                foreach (var tag in group.List.Skip(i).Take(5))
                {
                    var captured = tag;
                    var btn = new Button
                    {
                        Content = captured.Name,
                        CornerRadius = new CornerRadius(12),
                        Padding = new Thickness(9, 3, 9, 3),
                        FontSize = 11.5,
                        Style = string.Equals(_songListTagId, captured.Id, StringComparison.Ordinal) ? accent : normal,
                    };
                    btn.Click += (_, _) =>
                    {
                        SongListTagsFlyout.Hide();
                        SelectSongListTag(captured.Id, captured.Name);
                    };
                    row.Children.Add(btn);
                }
                groupPanel.Children.Add(row);
            }
            SongListAllGroupsPanel.Children.Add(groupPanel);
        }
    }

    private void SelectSongListTag(string tagId, string tagName)
    {
        _songListTagId = tagId;
        _songListTagName = tagName;
        if (_songListTagsCache.TryGetValue(_songListSource, out var cached))
        {
            RebuildSongListTagPills(cached.Hot, cached.Groups);
        }
        _ = LoadSongListsAsync(_songListSource);
    }

    private async Task LoadSongListsAsync(string source)
    {
        SongListsSpinner.IsActive = true;
        SongListsSpinner.Visibility = Visibility.Visible;
        SongListBackBtn.Visibility = Visibility.Collapsed;
        SongListTagsBar.Visibility = Visibility.Visible;
        SongListDetailTracks.Visibility = Visibility.Collapsed;
        SongListsGrid.Visibility = Visibility.Visible;
        _songListOpenedFromSearch = false;
        UpdateSongListsHeaderText();

        try
        {
            var page = await _sdk.GetSongListsAsync(source, sortId: _songListSort, tagId: _songListTagId, page: 1);
            if (_songListSource != source) return;
            _songListCards.Clear();
            foreach (var item in page.List)
            {
                _songListCards.Add(new SongListCardVm(item));
            }
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Song lists failed: {ex.Message}", $"歌单加载失败：{ex.Message}"));
        }
        finally
        {
            SongListsSpinner.IsActive = false;
            SongListsSpinner.Visibility = Visibility.Collapsed;
        }
    }

    private async void OnSongListCardClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is not SongListCardVm card) return;
        await OpenSongListDetailAsync(card.Item, fromSearch: false);
    }

    private async Task OpenSongListDetailAsync(SongListItem item, bool fromSearch)
    {
        _songListOpenedFromSearch = fromSearch;
        if (fromSearch)
        {
            ShowPage(SongListsPage);
        }
        SongListsSpinner.IsActive = true;
        SongListsSpinner.Visibility = Visibility.Visible;
        try
        {
            var detail = await _sdk.GetSongListDetailAsync(item.Source, item.Id, page: 1);
            _songListDetailRows.Clear();
            for (int i = 0; i < detail.Tracks.Count; i++)
            {
                _songListDetailRows.Add(new TrackRowVm(i + 1, detail.Tracks[i]));
            }
            SongListsHeader.Text = detail.Name;
            SongListBackBtn.Visibility = Visibility.Visible;
            SongListTagsBar.Visibility = Visibility.Collapsed;
            SongListsGrid.Visibility = Visibility.Collapsed;
            SongListDetailTracks.Visibility = Visibility.Visible;
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Failed to open playlist: {ex.Message}", $"打开歌单失败：{ex.Message}"));
        }
        finally
        {
            SongListsSpinner.IsActive = false;
            SongListsSpinner.Visibility = Visibility.Collapsed;
        }
    }

    private void OnSongListBackClick(object sender, RoutedEventArgs e)
    {
        bool goBackToSearch = _songListOpenedFromSearch;
        _songListOpenedFromSearch = false;
        SongListBackBtn.Visibility = Visibility.Collapsed;
        SongListTagsBar.Visibility = Visibility.Visible;
        SongListDetailTracks.Visibility = Visibility.Collapsed;
        SongListsGrid.Visibility = Visibility.Visible;
        UpdateSongListsHeaderText();
        if (goBackToSearch)
        {
            ShowPage(SearchPage);
        }
    }

    private void OnSongListDetailTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is TrackRowVm row)
        {
            SetQueueAndPlay(_songListDetailRows.Select(r => r.Track).ToList(), row.Track);
        }
    }

    // MARK: - Leaderboards

    private void OnLeaderboardSourceClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string src)
        {
            _leaderboardSource = src;
            RefreshLeaderboardPillStyles();
            _ = LoadLeaderboardsAsync(src);
        }
    }

    private void RefreshLeaderboardPillStyles()
    {
        SetPillActive(LbSrcWyBtn, _leaderboardSource == "wy");
        SetPillActive(LbSrcKwBtn, _leaderboardSource == "kw");
        SetPillActive(LbSrcTxBtn, _leaderboardSource == "tx");
        SetPillActive(LbSrcKgBtn, _leaderboardSource == "kg");
        SetPillActive(LbSrcMgBtn, _leaderboardSource == "mg");
    }

    private async Task LoadLeaderboardsAsync(string source)
    {
        RefreshLeaderboardPillStyles();
        LeaderboardsSpinner.IsActive = true;
        LeaderboardsSpinner.Visibility = Visibility.Visible;
        try
        {
            var boards = await _sdk.GetLeaderboardsAsync(source);
            _leaderboardRows.Clear();
            foreach (var b in boards) _leaderboardRows.Add(new LeaderboardRowVm(b));
            if (_leaderboardRows.Count > 0)
            {
                LeaderboardList.SelectedIndex = 0;
            }
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Leaderboards failed: {ex.Message}", $"排行榜加载失败：{ex.Message}"));
        }
        finally
        {
            LeaderboardsSpinner.IsActive = false;
            LeaderboardsSpinner.Visibility = Visibility.Collapsed;
        }
    }

    private async void OnLeaderboardSelected(object sender, SelectionChangedEventArgs e)
    {
        if (LeaderboardList.SelectedItem is not LeaderboardRowVm vm) return;
        LeaderboardsSpinner.IsActive = true;
        LeaderboardsSpinner.Visibility = Visibility.Visible;
        try
        {
            var detail = await _sdk.GetLeaderboardDetailAsync(vm.Item.Source, vm.Item.BangId, page: 1);
            _leaderboardTrackRows.Clear();
            for (int i = 0; i < detail.Tracks.Count; i++)
            {
                _leaderboardTrackRows.Add(new TrackRowVm(i + 1, detail.Tracks[i]));
            }
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Board tracks failed: {ex.Message}", $"榜单歌曲加载失败：{ex.Message}"));
        }
        finally
        {
            LeaderboardsSpinner.IsActive = false;
            LeaderboardsSpinner.Visibility = Visibility.Collapsed;
        }
    }

    private void OnLeaderboardTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is TrackRowVm row)
        {
            SetQueueAndPlay(_leaderboardTrackRows.Select(r => r.Track).ToList(), row.Track);
        }
    }

    // MARK: - Custom Source Import

    private static string SavedSourceUrlPath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Xmusic",
        "custom_source_url.txt"
    );

    private async Task LoadSavedCustomSourceIfPresentAsync()
    {
        // Import the legacy URL only once. An empty persisted pool means the user
        // removed the last source; do not bring it back on the next launch.
        if (_storage?.GetItem(UserApiPoolRepository.KeyStore) is null && File.Exists(SavedSourceUrlPath))
        {
            string savedUrl = (await File.ReadAllTextAsync(SavedSourceUrlPath)).Trim();
            if (!string.IsNullOrWhiteSpace(savedUrl))
            {
                await ImportCustomSourceAsync(savedUrl);
                return;
            }
        }
        await LoadAllSavedPoolSourcesAsync();
    }

    private async void OnLoadCustomSourceClick(object sender, RoutedEventArgs e)
    {
        string url = CustomSourceUrlBox.Text.Trim();
        if (url.Length == 0) return;

        await RunSourceOperationAsync(async () =>
        {
            await ImportCustomSourceAsync(url);
            if (_lifetimeCts.IsCancellationRequested) return;
            ShowToast(AppStrings.T($"Loaded source: {_loadedSourceName}", $"已加载音源：{_loadedSourceName}"));
        });
    }

    private async Task ImportCustomSourceAsync(string url)
    {
        if (_userApiPool is null) throw new InvalidOperationException(AppStrings.T("Source storage unavailable", "音源存储不可用"));
        CustomSourceStatusText.Text = AppStrings.T("Loading custom source script…", "正在加载自定义音源脚本…");
        var source = await _sdk.FetchCustomSourceScriptAsync(url, _lifetimeCts.Token);
        var existing = _userApiPool.GetSources().FirstOrDefault(s => s.SourceUrl == url);
        if (existing is not null) source = source with { Id = existing.Id, AllowShowUpdateAlert = existing.AllowShowUpdateAlert };
        await Task.Run(() => _sdk.LoadCustomSourceById(source.Id, source.Name, source.Script, setActive: true));
        if (_lifetimeCts.IsCancellationRequested) return;
        _userApiPool.AddOrUpdate(source);
        _failedSources.Remove(source.Id);
        ShowActiveSource(source);
    }

    private void ShowActiveSource(StoredUserApiSource source)
    {
        _loadedSourceName = source.Name;
        CustomSourceUrlBox.Text = source.SourceUrl;
        CustomSourceStatusText.Text = AppStrings.T($"Active custom source: {source.Name}", $"当前自定义音源：{source.Name}");
        SaveActiveSourcePreference();
    }

    private void SaveActiveSourcePreference()
    {
        _settings = _settings with { ApiSource = _sdk.ActiveCustomSourceId ?? string.Empty };
        SaveAppSettings(markSyncDirty: SyncSourcesToggle.IsOn);
    }

    // MARK: - Playback & Queue

    private void SetQueueAndPlay(List<MusicTrack> tracks, MusicTrack target)
    {
        _queue = tracks;
        _planner.SyncQueue(_queue, target.Id);
        _queueRows.Clear();
        for (int i = 0; i < _queue.Count; i++)
        {
            _queueRows.Add(new TrackRowVm(i + 1, _queue[i]));
        }
        RefreshQueueCardTitle();
        _ = PlayTrackAsync(target);
    }

    private void RefreshQueueCardTitle()
    {
        QueueCardTitle.Text = _queue.Count > 0
            ? AppStrings.T($"Up Next ({_queue.Count})", $"待播清单 ({_queue.Count})")
            : AppStrings.T("Up Next", "待播清单");
    }

    private async Task PlayTrackAsync(MusicTrack track)
    {
        var request = _playback.Select(track);
        if (_isPlaying) OnPlaybackStateChanged(false);
        var stopPrevious = _audio.StopPreviousAsync(request);
        _parsedLyrics = ParsedLyrics.Empty;
        _activeLyricIdx = -1;
        _lastDisplayedSec = -1;
        _lastDisplayedDurSec = -1;
        _lyricRows.Clear();
        _lastUiPhase = $"PlayTrack:{track.Source}";
        Program.LogInfo("Play", $"Requesting track '{track.Name}' ({track.Source}/{track.Id})");
        RefreshFavoriteButtonState();

        DockTrackTitle.Text = track.Name;
        DockTrackSubtitle.Text = AppStrings.T($"{track.Singer} · Resolving…", $"{track.Singer} · 解析音源中…");
        NowPlayingTitle.Text = track.Name;
        NowPlayingArtist.Text = track.Singer;

        ImageSource? art = (!string.IsNullOrWhiteSpace(track.Img) && Uri.TryCreate(track.Img, UriKind.Absolute, out var uri))
            ? new BitmapImage(uri)
            : null;
        DockCoverImage.Source = art;
        NowPlayingCoverImage.Source = art;
        SyncMiniPlayerState();
        UpdateDesktopLyricsCurrentLine();

        try { _smtc?.UpdateMetadata(track); } catch { }

        await stopPrevious;
        if (request.IsCancellationRequested) return;
        DockTimeText.Text = "00:00 / 00:00";
        NpElapsedText.Text = NpDurationText.Text = "00:00";
        DockProgressBar.UpdateState(0, false, !_isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);
        NowPlayingProgressBar.UpdateState(0, false, _isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);

        // Local audio file playback bypasses online SDK URL resolution
        if (!string.IsNullOrWhiteSpace(track.LocalPath) && File.Exists(track.LocalPath))
        {
            DockTrackSubtitle.Text = AppStrings.T($"{track.Singer} · LOCAL", $"{track.Singer} · 本地");
            _audio.PlayLocalFile(track.LocalPath, request);
            return;
        }

        // Fetch lyrics concurrently
        _ = LoadLyricsForTrackAsync(track, request);

        try
        {
            var resolved = _userApiPool is not null && _userApiPool.GetSources().Count > 0
                ? await _userApiPool.ResolveWithFailoverAsync(_sdk, track, _settings.PlayQuality, _settings.AutoSwitchApiSource, _settings.AutoSwitchQuality, request)
                : await _sdk.ResolveMusicUrlAsync(track, preferredQuality: _settings.PlayQuality);
            if (request.IsCancellationRequested) return;
            DockTrackSubtitle.Text = $"{track.Singer} · {resolved.Quality.ToUpperInvariant()}";
            await _audio.PlayUrlAsync(track.Id, resolved.Quality, resolved.Url, request);
        }
        catch (Exception ex)
        {
            if (request.IsCancellationRequested) return;
            Program.LogCrash("PlayTrackAsync", ex);
            DockTrackSubtitle.Text = track.Singer;
            ShowToast(string.IsNullOrEmpty(_loadedSourceName)
                ? AppStrings.T("Load a custom music source in Settings to play online tracks", "请在「设置」中加载自定义音源以播放在线歌曲")
                : AppStrings.T($"Failed to resolve track: {ex.Message}", $"音源解析失败：{ex.Message}"), durationSec: 4.5);
        }
    }

    private async Task LoadLyricsForTrackAsync(MusicTrack track, CancellationToken ct)
    {
        try
        {
            var info = await _sdk.GetLyricAsync(track);
            if (ct.IsCancellationRequested) return;
            var parsed = LyricEngine.Parse(info);
            _parsedLyrics = parsed;
            _activeLyricIdx = -1;
            _lyricRows.Clear();
            foreach (var line in parsed.Lines)
            {
                _lyricRows.Add(new LyricLineVm(line));
            }
        }
        catch
        {
            // Keep empty lyrics cleanly
        }
    }

    private void OnPlaybackStateChanged(bool playing)
    {
        _lastUiPhase = playing ? "PlaybackStarted" : "PlaybackPaused";
        _isPlaying = playing;
        string glyph = playing ? "\uE769" : "\uE768";
        PlayPauseIcon.Glyph = glyph;
        NpPlayPauseIcon.Glyph = glyph;
        SyncMiniPlayerState();
        try { _smtc?.UpdatePlaybackState(playing); } catch { }
        FluidBg.SetState(_isNowPlayingOpen, playing);

        if (playing)
        {
            _lastStatsTickMs = Environment.TickCount64;
            _tickTimer.Start();
        }
        else
        {
            _tickTimer.Stop();
            // Render one settled frame so wave/bars transition cleanly when paused
            double dur = _audio.DurationSeconds;
            double p01 = dur > 0 ? Math.Clamp(_audio.PositionSeconds / dur, 0.0, 1.0) : 0.0;
            DockProgressBar.UpdateState(p01, false, !_isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);
            if (_isNowPlayingOpen)
            {
                NowPlayingProgressBar.UpdateState(p01, false, true, ReadOnlySpan<float>.Empty, 0f);
            }
        }

        if (_isNowPlayingOpen)
        {
            Motion.AnimateScale(NowPlayingCover, playing ? 1.0f : Motion.Scale(0.94f), Motion.Breath);
        }
    }

    private void OnProgressTick(object? sender, object e)
    {
        _lastUiPhase = "ProgressTick";
        Volatile.Write(ref _lastUiHeartbeatMs, Environment.TickCount64);

        if (_isPlaying && _currentTrack is not null)
        {
            long nowMs = Environment.TickCount64;
            long deltaMs = _lastStatsTickMs > 0 ? Math.Clamp(nowMs - _lastStatsTickMs, 0, 500) : 33;
            _lastStatsTickMs = nowMs;
            _stats?.OnPlaybackTick(_currentTrack, deltaMs);
        }

        double pos = _audio.PositionSeconds;
        double dur = _audio.DurationSeconds;
        double p01 = dur > 0 ? Math.Clamp(pos / dur, 0.0, 1.0) : 0.0;

        bool needSpectrum = _isNowPlayingOpen || DockProgressBar.Effect != ProgressEffect.Off;
        float bass = needSpectrum ? _audio.Spectrum.SampleBands(_spectrumBuf) : 0f;

        if (_isNowPlayingOpen)
        {
            FluidBg.AdvanceFrame(bass);
            NowPlayingProgressBar.UpdateState(p01, _isPlaying, true, _spectrumBuf, bass);
        }
        else
        {
            DockProgressBar.UpdateState(p01, _isPlaying, true, _spectrumBuf, bass);
        }

        int posSec = (int)pos;
        int durSec = (int)dur;
        if (posSec != _lastDisplayedSec || durSec != _lastDisplayedDurSec)
        {
            _lastDisplayedSec = posSec;
            _lastDisplayedDurSec = durSec;
            string posStr = FormatTime(pos);
            string durStr = FormatTime(dur);
            DockTimeText.Text = $"{posStr} / {durStr}";
            if (_isNowPlayingOpen)
            {
                NpElapsedText.Text = posStr;
                NpDurationText.Text = durStr;
            }
        }

        if (_parsedLyrics.Lines.Count > 0)
        {
            int nextIdx = LyricEngine.ActiveLineIndex(_parsedLyrics, (int)(pos * 1000));
            if (nextIdx != _activeLyricIdx)
            {
                if (_activeLyricIdx >= 0 && _activeLyricIdx < _lyricRows.Count)
                {
                    _lyricRows[_activeLyricIdx].IsActive = false;
                }
                _activeLyricIdx = nextIdx;
                if (_activeLyricIdx >= 0 && _activeLyricIdx < _lyricRows.Count)
                {
                    var activeVm = _lyricRows[_activeLyricIdx];
                    activeVm.IsActive = true;
                    DockTrackSubtitle.Text = activeVm.Text;
                    UpdateDesktopLyricsCurrentLine();
                    if (_isNowPlayingOpen)
                    {
                        LyricListView.ScrollIntoView(activeVm, ScrollIntoViewAlignment.Default);
                    }
                }
            }
        }
        _lastUiPhase = "Idle";
    }

    private void OnSeekProgress01(double p01)
    {
        double dur = _audio.DurationSeconds;
        if (dur > 0)
        {
            _audio.Seek(p01 * dur);
        }
    }

    private void OnLyricLineClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is LyricLineVm vm)
        {
            _audio.Seek(vm.Line.TimeMs / 1000.0);
        }
    }

    private void OnTogglePlayClick(object sender, RoutedEventArgs e) => _audio.TogglePlayPause();
    private void OnNextClick(object sender, RoutedEventArgs e) => PlayNextManual();
    private void OnPrevClick(object sender, RoutedEventArgs e) => PlayPrevious();

    private void PlayNextManual()
    {
        var next = _planner.AdvanceNextTrack(_queue, _currentTrack?.Id, _playMode, fromTrackEnd: false);
        if (next is not null) _ = PlayTrackAsync(next);
    }

    private void PlayNextAuto()
    {
        var next = _planner.AdvanceNextTrack(_queue, _currentTrack?.Id, _playMode, fromTrackEnd: true);
        if (next is not null) _ = PlayTrackAsync(next);
    }

    private void PlayPrevious()
    {
        var prev = _planner.PreviousTrack(_queue, _currentTrack?.Id, _playMode);
        if (prev is not null) _ = PlayTrackAsync(prev);
    }

    private void OnCyclePlayModeClick(object sender, RoutedEventArgs e)
    {
        _playMode = PlaybackQueuePlanner.CyclePlayMode(_playMode);
        UpdatePlayModeIcon();
        _settings = _settings with { WinPlayMode = _playMode };
        SaveAppSettings(markSyncDirty: false);
        string modeLabel = _playMode switch
        {
            PlayMode.SingleLoop => AppStrings.T("Single Loop", "单曲循环"),
            PlayMode.Random => AppStrings.T("Shuffle", "随机播放"),
            PlayMode.ListOrder => AppStrings.T("Sequential", "顺序播放"),
            _ => AppStrings.T("List Loop", "列表循环"),
        };
        ShowToast(AppStrings.T($"Play mode: {modeLabel}", $"播放模式：{modeLabel}"));
    }

    private void OnVolumeChanged(object sender, Microsoft.UI.Xaml.Controls.Primitives.RangeBaseValueChangedEventArgs e)
    {
        _audio.SetVolume((float)(e.NewValue / 100.0));
    }

    private void OnToggleQueueClick(object sender, RoutedEventArgs e)
    {
        bool show = QueueCard.Visibility != Visibility.Visible;
        if (show) CommentsCard.Visibility = Visibility.Collapsed;
        QueueCard.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
    }

    private void OnQueueTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is TrackRowVm row)
        {
            _ = PlayTrackAsync(row.Track);
        }
    }

    // MARK: - Audio / Visual Settings

    private void OnWasapiExclusiveToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _audio.SetOutputConfiguration(deviceId: null, exclusiveMode: WasapiExclusiveToggle.IsOn);
        _settings = _settings with { WinWasapiExclusive = WasapiExclusiveToggle.IsOn };
        SaveAppSettings(markSyncDirty: false);
    }

    private void OnSelectEffectWave(object sender, RoutedEventArgs e) => SetProgressEffect(ProgressEffect.Wave);
    private void OnSelectEffectBars(object sender, RoutedEventArgs e) => SetProgressEffect(ProgressEffect.Bars);
    private void OnSelectEffectOff(object sender, RoutedEventArgs e) => SetProgressEffect(ProgressEffect.Off);

    private void SetProgressEffect(ProgressEffect effect)
    {
        DockProgressBar.Effect = effect;
        NowPlayingProgressBar.Effect = effect;
        DockProgressBar.ForceRedraw();
        NowPlayingProgressBar.ForceRedraw();
        RefreshEffectButtons();
        if (!_isSyncingSettingsControls)
        {
            _settings = _settings with { WinProgressEffect = effect };
            SaveAppSettings(markSyncDirty: false);
        }
    }

    private void RefreshEffectButtons()
    {
        SetPillActive(EffectWaveBtn, DockProgressBar.Effect == ProgressEffect.Wave);
        SetPillActive(EffectBarsBtn, DockProgressBar.Effect == ProgressEffect.Bars);
        SetPillActive(EffectOffBtn, DockProgressBar.Effect == ProgressEffect.Off);
    }

    private void RefreshMotionTelemetry()
    {
        string styleLabel = Motion.Style == InterfaceMotion.Lively
            ? AppStrings.T("Lively", "灵动")
            : AppStrings.T("Calm", "克制");
        ToggleMotionBtn.Content = AppStrings.T($"Motion: {styleLabel}", $"动效：{styleLabel}");
        string reducedLabel = Motion.IsReduced ? AppStrings.T("On", "开启") : AppStrings.T("Off", "关闭");
        MotionStatusText.Text = AppStrings.T(
            $"Style: {styleLabel} | System Reduce Motion: {reducedLabel} | CoverOpen: {Motion.CoverOpen.PeriodSec * 1000:0}ms / ζ={Motion.CoverOpen.DampingRatio:0.00}",
            $"风格：{styleLabel} | 系统减弱动态效果：{reducedLabel} | 展开时长：{Motion.CoverOpen.PeriodSec * 1000:0}ms / ζ={Motion.CoverOpen.DampingRatio:0.00}"
        );
    }

    private void OnToggleMotionClick(object sender, RoutedEventArgs e)
    {
        var next = Motion.Style == InterfaceMotion.Lively ? InterfaceMotion.Calm : InterfaceMotion.Lively;
        Motion.Apply(next);
        RefreshMotionTelemetry();
        _settings = _settings with { WinInterfaceMotion = next };
        SaveAppSettings(markSyncDirty: false);
    }

    // MARK: - Velopack Updates

    private async void OnUpdatePrimaryActionClick(object sender, RoutedEventArgs e)
    {
        if (_updater.IsDownloadedReady)
        {
            _updater.ApplyDownloadedUpdateAndRestart();
            return;
        }
        if (_updater.HasAvailableUpdate)
        {
            await _updater.DownloadPendingUpdateAsync(applyOnQuit: true);
            return;
        }
        await _updater.CheckForUpdatesAsync(userInitiated: true);
    }

    private void OnSelectStableChannelClick(object sender, RoutedEventArgs e) => _updater.SetChannel(WindowsUpdateChannel.Stable, true);
    private void OnSelectDevChannelClick(object sender, RoutedEventArgs e) => _updater.SetChannel(WindowsUpdateChannel.Dev, true);

    private void OnAutoCheckToggled(object sender, RoutedEventArgs e)
    {
        if (!_isSyncingUpdateControls) _updater.SetAutoCheckEnabled(AutoCheckToggle.IsOn);
    }

    private void OnAutoDownloadToggled(object sender, RoutedEventArgs e)
    {
        if (!_isSyncingUpdateControls) _updater.SetAutoDownloadOnQuit(AutoDownloadToggle.IsOn);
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
                    ? AppStrings.T("New", "新版")
                    : $"v{_updater.AvailableVersion}";
            }

            string channelLabel = _updater.CurrentChannel == WindowsUpdateChannel.Dev
                ? AppStrings.T("Dev Preview", "开发预览版")
                : AppStrings.T("Stable", "稳定版");
            string checkedText = _updater.LastCheckedAt is { } ts
                ? AppStrings.T($" · Checked {ts.ToLocalTime():HH:mm}", $" · 检查于 {ts.ToLocalTime():HH:mm}")
                : string.Empty;
            UpdateVersionSubtitle.Text = $"v{_updater.CurrentVersion} ({channelLabel}){checkedText}";

            if (!_updater.IsInstalled)
            {
                UpdateStatusTitle.Text = AppStrings.T(
                    "Local Build (install Setup.exe to enable auto-updates)",
                    "本地开发构建（安装 Setup.exe 后启用自动更新）"
                );
                UpdatePrimaryBtn.Content = AppStrings.T("Check for Updates", "检查更新");
                UpdatePrimaryBtn.IsEnabled = false;
            }
            else if (_updater.IsDownloading)
            {
                UpdateStatusTitle.Text = AppStrings.T(
                    $"Downloading v{_updater.AvailableVersion} ({_updater.DownloadProgressPercent}%)…",
                    $"正在下载 v{_updater.AvailableVersion}（{_updater.DownloadProgressPercent}%）…"
                );
                UpdatePrimaryBtn.Content = $"{_updater.DownloadProgressPercent}%";
                UpdatePrimaryBtn.IsEnabled = false;
            }
            else if (_updater.IsDownloadedReady)
            {
                UpdateStatusTitle.Text = AppStrings.T(
                    $"v{_updater.AvailableVersion} is ready to install",
                    $"v{_updater.AvailableVersion} 已下载完成，等待重启安装"
                );
                UpdatePrimaryBtn.Content = AppStrings.T("Restart to Update", "重启并更新");
                UpdatePrimaryBtn.IsEnabled = true;
            }
            else if (_updater.IsChecking)
            {
                UpdateStatusTitle.Text = AppStrings.T("Checking for updates…", "正在检查更新…");
                UpdatePrimaryBtn.Content = AppStrings.T("Checking…", "检查中…");
                UpdatePrimaryBtn.IsEnabled = false;
            }
            else if (hasUpdate)
            {
                UpdateStatusTitle.Text = AppStrings.T(
                    $"New version v{_updater.AvailableVersion} available",
                    $"发现新版本 v{_updater.AvailableVersion}"
                );
                UpdatePrimaryBtn.Content = AppStrings.T("Update Now", "立即更新");
                UpdatePrimaryBtn.IsEnabled = true;
            }
            else
            {
                UpdateStatusTitle.Text = AppStrings.T("You're up to date", "已是最新版本");
                UpdatePrimaryBtn.Content = AppStrings.T("Check for Updates", "检查更新");
                UpdatePrimaryBtn.IsEnabled = true;
            }

            UpdateProgressBar.Visibility = _updater.IsDownloading ? Visibility.Visible : Visibility.Collapsed;
            UpdateProgressBar.Value = _updater.DownloadProgressPercent;

            bool hasError = !string.IsNullOrWhiteSpace(_updater.LastErrorMessage);
            UpdateErrorText.Visibility = hasError ? Visibility.Visible : Visibility.Collapsed;
            UpdateErrorText.Text = _updater.LastErrorMessage ?? string.Empty;

            SetPillActive(ChannelStableBtn, _updater.CurrentChannel == WindowsUpdateChannel.Stable);
            SetPillActive(ChannelDevBtn, _updater.CurrentChannel == WindowsUpdateChannel.Dev);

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

    // MARK: - Immersive Now Playing Cover Flight Transition

    private async void OnToggleNowPlayingClick(object sender, RoutedEventArgs e)
    {
        _lastUiPhase = "ToggleNowPlaying";
        _isNowPlayingOpen = !_isNowPlayingOpen;
        int gen = ++_nowPlayingAnimGen;
        Program.LogInfo("UI", $"NowPlaying toggled -> open={_isNowPlayingOpen}");

        var overlayVisual = ElementCompositionPreview.GetElementVisual(NowPlayingOverlay);
        if (_isNowPlayingOpen)
        {
            NowPlayingOverlay.Opacity = 1.0;
            NowPlayingMeta.Opacity = 1.0;
            NowPlayingLyrics.Opacity = 1.0;
            overlayVisual.Opacity = 0f;
            ElementCompositionPreview.GetElementVisual(NowPlayingMeta).Opacity = 0f;
            ElementCompositionPreview.GetElementVisual(NowPlayingLyrics).Opacity = 0f;

            NowPlayingOverlay.Visibility = Visibility.Visible;
            NowPlayingOverlay.UpdateLayout();
            NpElapsedText.Text = FormatTime(_audio.PositionSeconds);
            NpDurationText.Text = FormatTime(_audio.DurationSeconds);
            NowPlayingProgressBar.ForceRedraw();
        }
        else
        {
            DockProgressBar.ForceRedraw();
        }

        NowPlayingOverlay.IsHitTestVisible = _isNowPlayingOpen;
        UpdateTitleBarCaptionColors(_isNowPlayingOpen || RootGrid.ActualTheme == ElementTheme.Dark);
        FluidBg.SetState(_isNowPlayingOpen, _isPlaying);

        Motion.AnimateOpacity(NowPlayingOverlay, _isNowPlayingOpen ? 1f : 0f, durationMs: 160);

        float collapsedScale = 0.14f;
        float dx = 0f;
        float dy = 120f;
        float targetW = (float)Math.Max(1.0, NowPlayingCover.ActualWidth > 1 ? NowPlayingCover.ActualWidth : NowPlayingCover.Width);
        try
        {
            if (DockCoverButton.ActualWidth > 1 && NowPlayingCover.ActualWidth > 1)
            {
                var dockOrigin = DockCoverButton.TransformToVisual(RootGrid).TransformPoint(new Point(0, 0));
                var targetOrigin = NowPlayingCover.TransformToVisual(RootGrid).TransformPoint(new Point(0, 0));
                float dockW = (float)DockCoverButton.ActualWidth;
                collapsedScale = Math.Clamp(dockW / targetW, 0.08f, 0.9f);
                dx = (float)((dockOrigin.X + dockW * 0.5) - (targetOrigin.X + targetW * 0.5));
                dy = (float)((dockOrigin.Y + dockW * 0.5) - (targetOrigin.Y + targetW * 0.5));
            }
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.OnToggleNowPlayingClick.Transform", ex);
        }

        ElementCompositionPreview.SetIsTranslationEnabled(NowPlayingCover, true);
        var coverVisual = ElementCompositionPreview.GetElementVisual(NowPlayingCover);
        coverVisual.CenterPoint = new Vector3(targetW * 0.5f, targetW * 0.5f, 0f);

        if (_isNowPlayingOpen)
        {
            if (!Motion.IsReduced)
            {
                coverVisual.Scale = new Vector3(collapsedScale, collapsedScale, 1f);
                coverVisual.Properties.InsertVector3("Translation", new Vector3(dx, dy, 0f));
            }
            Motion.AnimateScale(NowPlayingCover, _isPlaying ? 1f : Motion.Scale(0.94f), Motion.CoverOpen);
            Motion.AnimateTranslation(NowPlayingCover, Vector3.Zero, Motion.CoverOpen);

            AnimateContentBlock(NowPlayingMeta, show: true, order: 0);
            AnimateContentBlock(NowPlayingLyrics, show: true, order: 1);
            if (_activeLyricIdx >= 0 && _activeLyricIdx < _lyricRows.Count)
            {
                LyricListView.ScrollIntoView(_lyricRows[_activeLyricIdx], ScrollIntoViewAlignment.Default);
            }
        }
        else
        {
            AnimateContentBlock(NowPlayingMeta, show: false, order: 0);
            AnimateContentBlock(NowPlayingLyrics, show: false, order: 1);

            Motion.AnimateScale(NowPlayingCover, collapsedScale, Motion.CoverClose);
            Motion.AnimateTranslation(NowPlayingCover, new Vector3(dx, dy, 0f), Motion.CoverClose);

            await Task.Delay(190);
            if (gen == _nowPlayingAnimGen && !_isNowPlayingOpen)
            {
                NowPlayingOverlay.Visibility = Visibility.Collapsed;
            }
        }
        _lastUiPhase = "Idle";
    }

    private static void AnimateContentBlock(UIElement block, bool show, int order)
    {
        ElementCompositionPreview.SetIsTranslationEnabled(block, true);
        var visual = ElementCompositionPreview.GetElementVisual(block);
        if (show)
        {
            if (!Motion.IsReduced)
            {
                visual.Properties.InsertVector3("Translation", new Vector3(0f, 16f, 0f));
            }
            int delayMs = 35 + order * 20;
            Motion.AnimateOpacity(block, 1f, durationMs: 150, delayMs: delayMs);
            Motion.AnimateTranslation(block, Vector3.Zero, Motion.ContentIn, TimeSpan.FromMilliseconds(delayMs));
        }
        else
        {
            Motion.AnimateOpacity(block, 0f, durationMs: 100);
            Motion.AnimateTranslation(block, new Vector3(0f, 12f, 0f), Motion.CoverClose);
        }
    }

    private async void ShowToast(string message, double durationSec = 2.6)
    {
        _toastCts?.Cancel();
        var cts = new CancellationTokenSource();
        _toastCts = cts;

        ToastText.Text = message;
        ToastBanner.Visibility = Visibility.Visible;
        Motion.AnimateOpacity(ToastBanner, 1f, durationMs: 160);
        try
        {
            await Task.Delay(TimeSpan.FromSeconds(durationSec), cts.Token);
            Motion.AnimateOpacity(ToastBanner, 0f, durationMs: 180);
            await Task.Delay(200, cts.Token);
            ToastBanner.Visibility = Visibility.Collapsed;
        }
        catch (TaskCanceledException) { }
    }

    private static string FormatTime(double sec)
    {
        if (!double.IsFinite(sec) || sec <= 0) return "00:00";
        var ts = TimeSpan.FromSeconds(sec);
        return ts.TotalHours >= 1 ? ts.ToString(@"h\:mm\:ss") : ts.ToString(@"mm\:ss");
    }
}
