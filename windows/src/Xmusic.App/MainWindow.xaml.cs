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
using Xmusic.Core.Storage;
using Xmusic.Core.Theme;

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
    private readonly ObservableCollection<SearchTipVm> _searchTipRows = [];
    private readonly ObservableCollection<SongListCardVm> _songListCards = [];
    private readonly ObservableCollection<TrackRowVm> _songListDetailRows = [];
    private readonly ObservableCollection<LeaderboardRowVm> _leaderboardRows = [];
    private readonly ObservableCollection<TrackRowVm> _leaderboardTrackRows = [];
    private readonly ObservableCollection<TrackRowVm> _queueRows = [];
    private readonly ObservableCollection<LyricLineVm> _lyricRows = [];

    private readonly Dictionary<string, (IReadOnlyList<SongListTag> Hot, IReadOnlyList<SongListTagGroup> Groups)> _songListTagsCache = new(StringComparer.OrdinalIgnoreCase);
    private readonly Dictionary<string, IReadOnlyList<string>> _hotSearchCache = new(StringComparer.OrdinalIgnoreCase);
    private CancellationTokenSource? _searchTipsCts;
    private bool _suppressSearchTips;

    private sealed record PreparedNextTrack(string TrackId, string PreferredQuality, string ResolvedQuality, string Url);
    private readonly Dictionary<string, ParsedLyrics> _lyricMemoryCache = new(StringComparer.Ordinal);
    private readonly Queue<string> _lyricMemoryOrder = new();
    private PreparedNextTrack? _preparedNextTrack;
    private CancellationTokenSource? _prefetchCts;
    private double _pendingResumePositionSec;
    private double _restoredDurationSec;
    private long _lastRecoverySaveMs;
    private double _lastNonZeroVolume = 85.0;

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
    private SongListDetailResult? _activeSongListDetail;
    private string _leaderboardSource = "wy";
    private int _lastSearchCount = -1;
    private string _lastSearchModeLabel = "songs";
    private bool _isPlaying;
    private bool _isNowPlayingOpen;
    private bool _isSyncingUpdateControls;
    private bool _isSyncingVolume;
    private FluidOrbPalette? _activeCoverPalette;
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

        Button? activeBtn = NavSearchBtn;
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
                "playlists" => null, // Active state lives on the selected playlist in SidebarPlaylistsPanel
                _ => NavFavoritesBtn,
            };
        }

        Button[] allNav =
        [
            NavSearchBtn, NavSongListsBtn, NavLeaderboardsBtn, NavPrivateRadioBtn,
            NavFavoritesBtn, NavHistoryBtn, NavLocalMusicBtn, SettingsBtn,
        ];
        foreach (var btn in allNav)
        {
            btn.Style = btn == activeBtn ? _navActiveStyle : _navIdleStyle;
        }
        RefreshSidebarPlaylists();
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

        _isSyncingSettingsControls = true;
        _isSyncingVolume = true;
        _isSyncingUpdateControls = true;
        try
        {
            InitializeComponent();
        }
        finally
        {
            _isSyncingSettingsControls = false;
            _isSyncingVolume = false;
            _isSyncingUpdateControls = false;
        }
        _audio.SetVolume((float)(VolumeSlider.Value / 100.0));
        ExtendsContentIntoTitleBar = true;
        try { SetTitleBar(TitleBarDragRegion); } catch { }
        TrySetWindowIconAndLogo();
        TrySetMicaBackdrop();

        SearchResultsList.ItemsSource = _searchRows;
        SearchSongListsGrid.ItemsSource = _searchSongListCards;
        SearchTipsList.ItemsSource = _searchTipRows;
        SongListsGrid.ItemsSource = _songListCards;
        SongListDetailTracks.ItemsSource = _songListDetailRows;
        LeaderboardList.ItemsSource = _leaderboardRows;
        LeaderboardTracksList.ItemsSource = _leaderboardTrackRows;
        QueueListView.ItemsSource = _queueRows;
        LyricListView.ItemsSource = _lyricRows;

        // Scrollbar-free horizontal wheel + left-button drag scrolling on all chip strips
        HorizontalDragScrollHelper.Attach(SearchSourceScroll);
        HorizontalDragScrollHelper.Attach(SongListHeaderScroll);
        HorizontalDragScrollHelper.Attach(SongListHotTagsScroll);
        HorizontalDragScrollHelper.Attach(LeaderboardHeaderScroll);
        HorizontalDragScrollHelper.Attach(StatsArtistsScroll);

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
        DockProgressBar.HoverPreviewChanged += OnDockProgressHoverPreview;
        NowPlayingProgressBar.SeekRequested += OnSeekProgress01;

        Motion.AttachBouncyPress(DockCoverButton, 0.90f);
        Motion.AttachBouncyPress(PlayPauseBtn, 0.86f);
        Motion.AttachBouncyPress(NpPlayPauseBtn, 0.88f);
        Motion.AttachBouncyPress(PrevBtn, 0.88f);
        Motion.AttachBouncyPress(NextBtn, 0.88f);
        Motion.AttachBouncyPress(CloseNowPlayingBtn, 0.92f);
        Motion.AttachBouncyPress(NpPlayModeBtn, 0.90f);
        Motion.AttachBouncyPress(NpFavoriteBtn, 0.90f);
        Motion.AttachBouncyPress(SongListPlayAllBtn, 0.92f);
        Motion.AttachBouncyPress(LeaderboardPlayAllBtn, 0.92f);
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
            _smtc.PlayRequested += () => DispatcherQueue.TryEnqueue(() =>
            {
                if (!_isPlaying) ToggleOrResumePlayback();
            });
            _smtc.PauseRequested += () => DispatcherQueue.TryEnqueue(() => _audio.Pause());
            _smtc.NextRequested += () => DispatcherQueue.TryEnqueue(() => PlayNextManual());
            _smtc.PreviousRequested += () => DispatcherQueue.TryEnqueue(PlayPrevious);
        }

        _updater.StateChanged += () => dispatcher.TryEnqueue(RefreshUpdateUi);
        _updater.LogMessage += (level, msg) =>
        {
            if (level == "WARN") Program.LogWarn("Updater", msg);
            else Program.LogInfo("Updater", msg);
        };
        _tickTimer.Tick += OnProgressTick;

        Closed += (_, _) =>
        {
            Program.LogInfo("App", "MainWindow closing");
            CancelNextTrackPrefetch();
            PersistPlaybackRecovery();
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
        RefreshSettingsTabStyles();
        RefreshMotionTelemetry();
        RefreshEffectButtons();
        RefreshUpdateUi();
        StartUiStallWatchdog();
        _updater.StartBackgroundCheckIfNeeded();
        _ = RunSourceOperationAsync(LoadSavedCustomSourceIfPresentAsync)
            .ContinueWith(_ => StartBackgroundSubscribedSourceRefreshIfNeeded(), TaskScheduler.Default);
        _ = LoadHotSearchForCurrentSourceAsync();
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
                var logoBmp = new BitmapImage(new Uri(pngPath));
                AboutLogoImage.Source = logoBmp;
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
        var accent = CoverPaletteCalculator.AdjustForThemeReadability(_effectiveAccentRgb, isLight);
        DockProgressBar.TrackColor = isLight
            ? Color.FromArgb(46, 0, 0, 0)
            : Color.FromArgb(56, 255, 255, 255);
        DockProgressBar.AccentColor = Color.FromArgb(255, accent.R, accent.G, accent.B);
        DockProgressBar.ForceRedraw();
    }

    internal TrackRowVm CreateTrackRowVm(int index, MusicTrack track) =>
        new(
            index,
            track,
            isCurrent: _currentTrack is not null && string.Equals(_currentTrack.Id, track.Id, StringComparison.Ordinal),
            isFavorite: _playlists?.IsFavorite(track.Id) == true
        );

    private void SyncAllTrackRowStates()
    {
        string? curId = _currentTrack?.Id;
        void UpdateCollection(ObservableCollection<TrackRowVm> rows)
        {
            foreach (var r in rows)
            {
                r.IsCurrent = curId is not null && string.Equals(r.Track.Id, curId, StringComparison.Ordinal);
                r.IsFavorite = _playlists?.IsFavorite(r.Track.Id) == true;
            }
        }

        UpdateCollection(_searchRows);
        UpdateCollection(_songListDetailRows);
        UpdateCollection(_leaderboardTrackRows);
        UpdateCollection(_libraryRows);
        UpdateCollection(_queueRows);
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
            AboutArchSubtitleText.Text = AppStrings.T(
                $"WinUI 3 NativeAOT · WASAPI 64-bit DSP · xmusic-sdk v{_sdk.CoreVersion}",
                $"WinUI 3 原生 AOT · WASAPI 64-bit 音效引擎 · xmusic-sdk v{_sdk.CoreVersion}"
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
            if (PlaylistActionOverlay.Visibility == Visibility.Visible)
            {
                ClosePlaylistModal();
                e.Handled = true;
            }
            else if (CommandPaletteOverlay.Visibility == Visibility.Visible)
            {
                CloseCommandPalette();
                e.Handled = true;
            }
            else if (SearchTipsCard.Visibility == Visibility.Visible)
            {
                HideSearchTips();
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
            ToggleOrResumePlayback();
            e.Handled = true;
        }
    }

    // MARK: - Search (Songs + Song Lists + Live Suggestions + Per-Platform Hot Search + History)

    private void HideSearchTips()
    {
        try { _searchTipsCts?.Cancel(); } catch { }
        SearchTipsCard.Visibility = Visibility.Collapsed;
        SearchTipsList.SelectedIndex = -1;
    }

    private void OnSearchInputTextChanged(object sender, TextChangedEventArgs e)
    {
        if (_suppressSearchTips) return;
        string kw = SearchInputBox.Text.Trim();
        if (kw.Length == 0)
        {
            HideSearchTips();
            _searchRows.Clear();
            _searchSongListCards.Clear();
            _lastSearchCount = -1;
            SearchStatusBanner.Visibility = Visibility.Collapsed;
            UpdateSearchPlaceholderAndVisibility();
            return;
        }
        _ = FetchSearchTipsDebouncedAsync(kw);
    }

    private void OnSearchInputGotFocus(object sender, RoutedEventArgs e)
    {
        string kw = SearchInputBox.Text.Trim();
        if (kw.Length > 0 && _searchTipRows.Count > 0 && SearchResultsList.Visibility != Visibility.Visible)
        {
            SearchTipsCard.Visibility = Visibility.Visible;
        }
    }

    private async void OnSearchInputLostFocus(object sender, RoutedEventArgs e)
    {
        await Task.Delay(160);
        if (SearchInputBox.FocusState == FocusState.Unfocused && SearchTipsList.FocusState == FocusState.Unfocused)
        {
            SearchTipsCard.Visibility = Visibility.Collapsed;
        }
    }

    private async Task FetchSearchTipsDebouncedAsync(string keyword)
    {
        try { _searchTipsCts?.Cancel(); } catch { }
        try { _searchTipsCts?.Dispose(); } catch { }
        var cts = CancellationTokenSource.CreateLinkedTokenSource(_lifetimeCts.Token);
        _searchTipsCts = cts;
        var ct = cts.Token;

        try
        {
            await Task.Delay(180, ct);
            if (ct.IsCancellationRequested) return;
            var tips = await _sdk.GetSearchTipsAsync(_searchSource, keyword);
            if (ct.IsCancellationRequested) return;
            if (!string.Equals(SearchInputBox.Text.Trim(), keyword, StringComparison.Ordinal)) return;

            _searchTipRows.Clear();
            foreach (string t in tips)
            {
                _searchTipRows.Add(new SearchTipVm(t));
            }
            SearchTipsList.SelectedIndex = -1;
            SearchTipsCard.Visibility = _searchTipRows.Count > 0 && SearchInputBox.FocusState != FocusState.Unfocused
                ? Visibility.Visible
                : Visibility.Collapsed;
        }
        catch (OperationCanceledException)
        {
        }
        catch
        {
            if (!ct.IsCancellationRequested)
            {
                SearchTipsCard.Visibility = Visibility.Collapsed;
            }
        }
    }

    private void OnSearchTipItemClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is SearchTipVm tip)
        {
            SubmitKeywordSearch(tip.Text);
        }
    }

    private void SubmitKeywordSearch(string keyword)
    {
        string clean = keyword.Trim();
        if (clean.Length == 0) return;
        _suppressSearchTips = true;
        try
        {
            SearchInputBox.Text = clean;
            SearchInputBox.SelectionStart = clean.Length;
        }
        finally
        {
            _suppressSearchTips = false;
        }
        HideSearchTips();
        _ = PerformSearchAsync();
    }

    private void OnSearchBoxKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (e.Key == VirtualKey.Down && SearchTipsCard.Visibility == Visibility.Visible && _searchTipRows.Count > 0)
        {
            int next = SearchTipsList.SelectedIndex < _searchTipRows.Count - 1 ? SearchTipsList.SelectedIndex + 1 : 0;
            SearchTipsList.SelectedIndex = next;
            e.Handled = true;
            return;
        }
        if (e.Key == VirtualKey.Up && SearchTipsCard.Visibility == Visibility.Visible && _searchTipRows.Count > 0)
        {
            int prev = SearchTipsList.SelectedIndex > 0 ? SearchTipsList.SelectedIndex - 1 : _searchTipRows.Count - 1;
            SearchTipsList.SelectedIndex = prev;
            e.Handled = true;
            return;
        }
        if (e.Key == VirtualKey.Escape && SearchTipsCard.Visibility == Visibility.Visible)
        {
            HideSearchTips();
            e.Handled = true;
            return;
        }
        if (e.Key == VirtualKey.Enter)
        {
            if (SearchTipsCard.Visibility == Visibility.Visible && SearchTipsList.SelectedItem is SearchTipVm selectedTip)
            {
                SubmitKeywordSearch(selectedTip.Text);
            }
            else
            {
                HideSearchTips();
                _ = PerformSearchAsync();
            }
            e.Handled = true;
        }
    }

    private void OnSearchSubmitClick(object sender, RoutedEventArgs e)
    {
        HideSearchTips();
        _ = PerformSearchAsync();
    }

    private void OnClearSearchHistoryClick(object sender, RoutedEventArgs e)
    {
        _searchHistory?.Clear();
        RefreshSearchHistoryUi();
    }

    private void RefreshSearchHistoryUi()
    {
        if (SearchHistorySection is null || SearchHistoryRowsPanel is null) return;
        var items = _searchHistory?.GetHistory() ?? Array.Empty<string>();
        SearchHistorySection.Visibility = items.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        SearchHistoryRowsPanel.Children.Clear();
        if (items.Count == 0) return;

        var normal = ResolveDefaultButtonStyle();
        for (int i = 0; i < items.Count; i += 6)
        {
            var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 7 };
            foreach (string kw in items.Skip(i).Take(6))
            {
                string captured = kw;
                var btn = new Button
                {
                    Content = captured,
                    Style = normal,
                    Padding = new Thickness(12, 5, 12, 5),
                    FontSize = 12,
                };
                btn.Click += (_, _) => SubmitKeywordSearch(captured);
                row.Children.Add(btn);
            }
            SearchHistoryRowsPanel.Children.Add(row);
        }
    }

    private string EffectiveHotSearchSource =>
        string.Equals(_searchSource, "all", StringComparison.OrdinalIgnoreCase) ? "wy" : _searchSource;

    private void UpdateHotSearchHeaderText()
    {
        if (HotSearchHeader is null) return;
        string plat = PlatformSources.DisplayName(EffectiveHotSearchSource, AppStrings.IsChinese);
        HotSearchHeader.Text = AppStrings.T($"Hot Searches · {plat}", $"热门搜索 · {plat}");
    }

    private void OnRefreshHotSearchClick(object sender, RoutedEventArgs e)
    {
        _hotSearchCache.Remove(EffectiveHotSearchSource);
        _ = LoadHotSearchForCurrentSourceAsync(forceRefresh: true);
    }

    private async Task LoadHotSearchForCurrentSourceAsync(bool forceRefresh = false)
    {
        string source = EffectiveHotSearchSource;
        UpdateHotSearchHeaderText();
        if (!forceRefresh && _hotSearchCache.TryGetValue(source, out var cached) && cached.Count > 0)
        {
            RenderHotSearchGrid(cached);
            return;
        }

        HotSearchSpinner.IsActive = true;
        HotSearchSpinner.Visibility = Visibility.Visible;
        try
        {
            var words = await _sdk.GetHotSearchAsync(source);
            var clean = words
                .Select(w => w?.Trim() ?? string.Empty)
                .Where(w => w.Length > 0)
                .Distinct(StringComparer.OrdinalIgnoreCase)
                .Take(20)
                .ToList();
            if (clean.Count > 0)
            {
                _hotSearchCache[source] = clean;
            }
            if (string.Equals(EffectiveHotSearchSource, source, StringComparison.OrdinalIgnoreCase))
            {
                RenderHotSearchGrid(clean.Count > 0 ? clean : FallbackHotKeywords);
            }
        }
        catch
        {
            if (string.Equals(EffectiveHotSearchSource, source, StringComparison.OrdinalIgnoreCase))
            {
                RenderHotSearchGrid(FallbackHotKeywords);
            }
        }
        finally
        {
            HotSearchSpinner.IsActive = false;
            HotSearchSpinner.Visibility = Visibility.Collapsed;
        }
    }

    private static readonly IReadOnlyList<string> FallbackHotKeywords =
    [
        "周杰伦", "林俊杰", "陈奕迅", "邓紫棋", "薛之谦",
        "Coldplay", "Taylor Swift", "YOASOBI", "陶喆", "毛不易",
    ];

    private void RenderHotSearchGrid(IReadOnlyList<string> words)
    {
        if (HotSearchGrid is null) return;
        HotSearchGrid.Children.Clear();
        HotSearchGrid.RowDefinitions.Clear();

        int count = Math.Min(20, words.Count);
        int rows = (count + 1) / 2;
        for (int r = 0; r < rows; r++)
        {
            HotSearchGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        }

        var ghostStyle = RootGrid.Resources.TryGetValue("GhostIconBtnStyle", out var gs) ? gs as Style : null;
        var accentBrush = ResolveThemeBrush("XmusicAccentBrush");

        for (int i = 0; i < count; i++)
        {
            string kw = words[i];
            int rank = i + 1;
            var contentGrid = new Grid { ColumnSpacing = 10, Padding = new Thickness(8, 6, 8, 6) };
            contentGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(22) });
            contentGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            var rankText = new TextBlock
            {
                Text = rank.ToString(),
                FontSize = 12.5,
                FontWeight = rank <= 3 ? Microsoft.UI.Text.FontWeights.Bold : Microsoft.UI.Text.FontWeights.SemiBold,
                Opacity = rank <= 3 ? 1.0 : 0.48,
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Center,
            };
            if (rank <= 3 && accentBrush is not null)
            {
                rankText.Foreground = accentBrush;
            }
            Grid.SetColumn(rankText, 0);
            contentGrid.Children.Add(rankText);

            var kwText = new TextBlock
            {
                Text = kw,
                FontSize = 13,
                FontWeight = rank <= 3 ? Microsoft.UI.Text.FontWeights.SemiBold : Microsoft.UI.Text.FontWeights.Normal,
                TextTrimming = TextTrimming.CharacterEllipsis,
                MaxLines = 1,
                VerticalAlignment = VerticalAlignment.Center,
            };
            Grid.SetColumn(kwText, 1);
            contentGrid.Children.Add(kwText);

            var btn = new Button
            {
                Content = contentGrid,
                Style = ghostStyle,
                CornerRadius = new CornerRadius(10),
                HorizontalAlignment = HorizontalAlignment.Stretch,
                HorizontalContentAlignment = HorizontalAlignment.Stretch,
            };
            if (i == 0)
            {
                Microsoft.UI.Xaml.Automation.AutomationProperties.SetAutomationId(btn, "HotSearchFirstItemBtn");
            }
            btn.Click += (_, _) => SubmitKeywordSearch(kw);

            Grid.SetRow(btn, i / 2);
            Grid.SetColumn(btn, i % 2);
            HotSearchGrid.Children.Add(btn);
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
            _ = LoadHotSearchForCurrentSourceAsync();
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

        HideSearchTips();
        _searchHistory?.Add(kw);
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
                    _searchRows.Add(CreateTrackRowVm(i + 1, result.List[i]));
                }
                _lastSearchCount = result.List.Count;
                _lastSearchModeLabel = "songs";
            }
            RefreshSearchStatusBanner();
            SearchStatusBanner.Visibility = Visibility.Visible;
            UpdateSearchPlaceholderAndVisibility();
            Program.LogInfo("Search", $"Query '{kw}' ({_searchMode}/{_searchSource}) -> {_lastSearchCount} result(s)");
        }
        catch (Exception ex)
        {
            _lastSearchCount = -1;
            Program.LogWarn("Search", $"Query '{kw}' ({_searchMode}/{_searchSource}) failed: {ex.Message}");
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
        SongListFilterPillsPanel.Visibility = Visibility.Visible;
        SongListTagsBar.Visibility = Visibility.Visible;
        SongListDetailHeroCard.Visibility = Visibility.Collapsed;
        SongListDetailTracks.Visibility = Visibility.Collapsed;
        SongListsGrid.Visibility = Visibility.Visible;
        _activeSongListDetail = null;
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
            _activeSongListDetail = detail;
            _songListDetailRows.Clear();
            for (int i = 0; i < detail.Tracks.Count; i++)
            {
                _songListDetailRows.Add(CreateTrackRowVm(i + 1, detail.Tracks[i]));
            }
            string plat = PlatformSources.DisplayName(detail.Source, AppStrings.IsChinese);
            string author = string.IsNullOrWhiteSpace(detail.Author) ? plat : detail.Author.Trim();
            string plays = string.IsNullOrWhiteSpace(detail.PlayCount) ? string.Empty : $" · ▶ {detail.PlayCount}";
            string countLabel = AppStrings.T($"{detail.Tracks.Count} tracks", $"{detail.Tracks.Count} 首歌曲");

            SongListsHeader.Text = AppStrings.T("Playlist Detail", "歌单详情");
            SongListHeroTitleText.Text = detail.Name;
            SongListHeroMetaText.Text = $"{plat} · {author}{plays} · {countLabel}";
            SongListHeroDescText.Text = string.IsNullOrWhiteSpace(detail.Description)
                ? AppStrings.T("Curated music selection across platforms.", "精选跨平台高品质歌单。")
                : detail.Description.Trim();
            string heroImg = !string.IsNullOrWhiteSpace(detail.Img) ? detail.Img : item.Img;
            SongListHeroCoverImage.Source = (!string.IsNullOrWhiteSpace(heroImg) && Uri.TryCreate(heroImg, UriKind.Absolute, out var heroUri))
                ? new BitmapImage(heroUri)
                : null;

            SongListBackBtn.Visibility = Visibility.Visible;
            SongListFilterPillsPanel.Visibility = Visibility.Collapsed;
            SongListTagsBar.Visibility = Visibility.Collapsed;
            SongListsGrid.Visibility = Visibility.Collapsed;
            SongListDetailHeroCard.Visibility = Visibility.Visible;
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
        _activeSongListDetail = null;
        SongListBackBtn.Visibility = Visibility.Collapsed;
        SongListFilterPillsPanel.Visibility = Visibility.Visible;
        SongListTagsBar.Visibility = Visibility.Visible;
        SongListDetailHeroCard.Visibility = Visibility.Collapsed;
        SongListDetailTracks.Visibility = Visibility.Collapsed;
        SongListsGrid.Visibility = Visibility.Visible;
        UpdateSongListsHeaderText();
        if (goBackToSearch)
        {
            ShowPage(SearchPage);
        }
    }

    private void OnSongListPlayAllClick(object sender, RoutedEventArgs e)
    {
        if (_songListDetailRows.Count == 0) return;
        var tracks = _songListDetailRows.Select(r => r.Track).ToList();
        SetQueueAndPlay(tracks, tracks[0]);
    }

    private void OnSaveOnlineSongListToLibraryClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null || _activeSongListDetail is not { } detail || detail.Tracks.Count == 0) return;
        var created = _playlists.CreateUserPlaylist(detail.Name, detail.Tracks, detail.Source, detail.Id);
        ShowToast(AppStrings.T($"Saved to My Playlists: '{created.Name}' ({detail.Tracks.Count} tracks)", $"已收藏到我的歌单「{created.Name}」（{detail.Tracks.Count} 首）"));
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
        LeaderboardActiveTitleText.Text = vm.Name;
        LeaderboardsSpinner.IsActive = true;
        LeaderboardsSpinner.Visibility = Visibility.Visible;
        try
        {
            var detail = await _sdk.GetLeaderboardDetailAsync(vm.Item.Source, vm.Item.BangId, page: 1);
            _leaderboardTrackRows.Clear();
            for (int i = 0; i < detail.Tracks.Count; i++)
            {
                _leaderboardTrackRows.Add(CreateTrackRowVm(i + 1, detail.Tracks[i]));
            }
            string plat = PlatformSources.DisplayName(vm.Item.Source, AppStrings.IsChinese);
            LeaderboardActiveCountText.Text = AppStrings.T(
                $"{plat} · {detail.Tracks.Count} tracks",
                $"{plat} · 共 {detail.Tracks.Count} 首热歌"
            );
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

    private void OnLeaderboardPlayAllClick(object sender, RoutedEventArgs e)
    {
        if (_leaderboardTrackRows.Count == 0) return;
        var tracks = _leaderboardTrackRows.Select(r => r.Track).ToList();
        SetQueueAndPlay(tracks, tracks[0]);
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
        RebuildQueueRows();
        _ = PlayTrackAsync(target);
    }

    private void RebuildQueueRows()
    {
        _queueRows.Clear();
        for (int i = 0; i < _queue.Count; i++)
        {
            _queueRows.Add(CreateTrackRowVm(i + 1, _queue[i]));
        }
        RefreshQueueCardTitle();
    }

    // MARK: - Desktop Row Inline Quick Actions & Right-Click Context Menu

    private void OnTrackRowFavoriteClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null || sender is not FrameworkElement fe || fe.Tag is not MusicTrack track) return;
        bool fav = _playlists.ToggleFavorite(track);
        RefreshFavoriteButtonState();
        SyncAllTrackRowStates();
        if (fav) Motion.AnimateLikeBurst(fe);
    }

    private void OnTrackRowPlayNextClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement fe && fe.Tag is MusicTrack track)
        {
            EnqueuePlayNext(track);
        }
    }

    private void EnqueuePlayNext(MusicTrack track)
    {
        if (_currentTrack is null || _queue.Count == 0)
        {
            SetQueueAndPlay([track], track);
            return;
        }
        if (!_queue.Any(t => string.Equals(t.Id, track.Id, StringComparison.Ordinal)))
        {
            int curIdx = _queue.FindIndex(t => string.Equals(t.Id, _currentTrack.Id, StringComparison.Ordinal));
            int insertIdx = curIdx >= 0 ? curIdx + 1 : _queue.Count;
            _queue.Insert(insertIdx, track);
        }
        _planner.InsertUpNext(track.Id, _currentTrack.Id, _queue);
        RebuildQueueRows();
        PersistPlaybackRecovery();
        if (_isPlaying) ScheduleNextTrackPrefetch();
        ShowToast(AppStrings.T($"Playing next: {track.Name}", $"已加入下一首播放：{track.Name}"));
    }

    private void OnTrackContextMenuOpening(object? sender, object e)
    {
        if (sender is not MenuFlyout flyout) return;
        MusicTrack? track = flyout.Items.OfType<MenuFlyoutItem>().FirstOrDefault()?.Tag as MusicTrack;
        bool isFav = track is not null && (_playlists?.IsFavorite(track.Id) == true);

        var items = flyout.Items.OfType<MenuFlyoutItem>().ToList();
        if (items.Count >= 5)
        {
            items[0].Text = AppStrings.T("Play Now", "立即播放");
            items[1].Text = AppStrings.T("Play Next", "下一首播放");
            items[2].Text = isFav
                ? AppStrings.T("Remove from Favorites", "取消喜欢")
                : AppStrings.T("Add to Favorites", "加入我喜欢的音乐");
            items[3].Text = AppStrings.T("Add to My Playlist", "添加到我的歌单");
            items[4].Text = AppStrings.T("View Track Comments", "查看歌曲评论");
        }
    }

    private void OnTrackMenuPlayNowClick(object sender, RoutedEventArgs e)
    {
        if (sender is MenuFlyoutItem item && item.Tag is MusicTrack track)
        {
            if (!_queue.Any(t => string.Equals(t.Id, track.Id, StringComparison.Ordinal)))
            {
                SetQueueAndPlay([track, .. _queue], track);
            }
            else
            {
                _ = PlayTrackAsync(track);
            }
        }
    }

    private void OnTrackMenuPlayNextClick(object sender, RoutedEventArgs e)
    {
        if (sender is MenuFlyoutItem item && item.Tag is MusicTrack track)
        {
            EnqueuePlayNext(track);
        }
    }

    private void OnTrackMenuFavoriteClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null || sender is not MenuFlyoutItem item || item.Tag is not MusicTrack track) return;
        _playlists.ToggleFavorite(track);
        RefreshFavoriteButtonState();
        SyncAllTrackRowStates();
    }

    private void OnTrackMenuAddToPlaylistClick(object sender, RoutedEventArgs e)
    {
        if (_playlists is null || sender is not MenuFlyoutItem item || item.Tag is not MusicTrack track) return;
        var lists = _playlists.GetUserPlaylists();
        UserPlaylistInfo target = lists.FirstOrDefault(p => p.Id == _activeLibraryListId)
            ?? lists.FirstOrDefault()
            ?? _playlists.CreateUserPlaylist(AppStrings.T("My Picks", "我的精选"));
        int added = _playlists.AddTracks(target.Id, [track]);
        ShowToast(added > 0
            ? AppStrings.T($"Added '{track.Name}' to '{target.Name}'", $"已将「{track.Name}」加入歌单「{target.Name}」")
            : AppStrings.T($"Already in '{target.Name}'", $"「{target.Name}」中已存在该歌曲"));
    }

    private async void OnTrackMenuCommentsClick(object sender, RoutedEventArgs e)
    {
        if (sender is not MenuFlyoutItem item || item.Tag is not MusicTrack track) return;
        if (_currentTrack?.Id != track.Id)
        {
            if (!_queue.Any(t => string.Equals(t.Id, track.Id, StringComparison.Ordinal)))
            {
                SetQueueAndPlay([track, .. _queue], track);
            }
            else
            {
                _ = PlayTrackAsync(track);
            }
        }
        QueueCard.Visibility = Visibility.Collapsed;
        CommentsCard.Visibility = Visibility.Visible;
        await LoadCommentsForCurrentTrackAsync(_commentsHotMode);
    }

    private void RefreshQueueCardTitle()
    {
        QueueCardTitle.Text = _queue.Count > 0
            ? AppStrings.T($"Up Next ({_queue.Count})", $"待播清单 ({_queue.Count})")
            : AppStrings.T("Up Next", "待播清单");
    }

    private void CancelNextTrackPrefetch()
    {
        try { _prefetchCts?.Cancel(); } catch { }
        try { _prefetchCts?.Dispose(); } catch { }
        _prefetchCts = null;
        _preparedNextTrack = null;
    }

    private void ScheduleNextTrackPrefetch()
    {
        CancelNextTrackPrefetch();
        if (_settings.CacheMaxSizeMb <= 0 || _currentTrack is not { } current) return;
        var nextTrack = _planner.PeekNextTrack(_queue, current.Id, _playMode, fromTrackEnd: true);
        if (nextTrack is null || string.Equals(nextTrack.Id, current.Id, StringComparison.Ordinal)) return;
        if (!string.IsNullOrWhiteSpace(nextTrack.LocalPath)) return;

        var cts = CancellationTokenSource.CreateLinkedTokenSource(_lifetimeCts.Token);
        _prefetchCts = cts;
        var ct = cts.Token;
        string anchorId = current.Id;
        string preferredQuality = _settings.PlayQuality;

        _ = Task.Run(async () =>
        {
            try
            {
                // Polite delay so current track playback start, lyrics, and cover palette get full bandwidth.
                await Task.Delay(1800, ct).ConfigureAwait(false);
                if (ct.IsCancellationRequested || _currentTrack?.Id != anchorId) return;

                var resolved = _userApiPool is not null && _userApiPool.GetSources().Count > 0
                    ? await _userApiPool.ResolveWithFailoverAsync(_sdk, nextTrack, preferredQuality, _settings.AutoSwitchApiSource, _settings.AutoSwitchQuality, ct).ConfigureAwait(false)
                    : await _sdk.ResolveMusicUrlAsync(nextTrack, preferredQuality: preferredQuality).ConfigureAwait(false);
                if (ct.IsCancellationRequested || _currentTrack?.Id != anchorId) return;

                _preparedNextTrack = new PreparedNextTrack(nextTrack.Id, preferredQuality, resolved.Quality, resolved.Url);
                string? cachedFile = await _audio.PrefetchUrlAsync(nextTrack.Id, resolved.Quality, resolved.Url, ct).ConfigureAwait(false);
                if (cachedFile is not null && !ct.IsCancellationRequested)
                {
                    Program.LogInfo("Prefetch", $"Cached next track '{nextTrack.Name}' ({resolved.Quality})");
                }

                // Also pre-warm lyrics in memory so track switch renders lyrics in 0ms.
                if (!ct.IsCancellationRequested && !_lyricMemoryCache.ContainsKey(nextTrack.Id))
                {
                    try
                    {
                        var info = await _sdk.GetLyricAsync(nextTrack).ConfigureAwait(false);
                        var parsed = LyricEngine.Parse(info);
                        if (parsed.Lines.Count > 0)
                        {
                            DispatcherQueue.TryEnqueue(() => StoreCachedLyrics(nextTrack.Id, parsed));
                        }
                    }
                    catch { }
                }
            }
            catch
            {
                // Best-effort background prefetch: never disturb active playback.
            }
        }, ct);
    }

    private void StoreCachedLyrics(string trackId, ParsedLyrics parsed)
    {
        if (_lyricMemoryCache.ContainsKey(trackId))
        {
            _lyricMemoryCache[trackId] = parsed;
            return;
        }
        _lyricMemoryCache[trackId] = parsed;
        _lyricMemoryOrder.Enqueue(trackId);
        while (_lyricMemoryOrder.Count > 24)
        {
            string oldest = _lyricMemoryOrder.Dequeue();
            _lyricMemoryCache.Remove(oldest);
        }
    }

    private void PersistPlaybackRecovery()
    {
        if (_storage is null) return;
        bool isUiSmoke = string.Equals(Environment.GetEnvironmentVariable("XMUSIC_UI_SMOKE"), "1", StringComparison.Ordinal);
        if (isUiSmoke) return;
        try
        {
            double pos = _audio.HasLoadedMedia ? _audio.PositionSeconds : _pendingResumePositionSec;
            double dur = _audio.HasLoadedMedia && _audio.DurationSeconds > 0
                ? _audio.DurationSeconds
                : (_restoredDurationSec > 0 ? _restoredDurationSec : (_currentTrack?.DurationSec ?? 0));

            var state = PlaybackRecoveryCodec.CreateState(
                _currentTrack,
                _queue,
                pos,
                dur,
                savePosition: _settings.SavePlayTime
            );
            if (state is null)
            {
                _storage.RemoveItem(PlaybackRecoveryCodec.StorageKey);
            }
            else
            {
                _storage.SetItem(PlaybackRecoveryCodec.StorageKey, PlaybackRecoveryCodec.Encode(state));
            }
            _lastRecoverySaveMs = Environment.TickCount64;
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.PersistPlaybackRecovery", ex);
        }
    }

    private void RestorePlaybackRecoveryIfNeeded()
    {
        if (_storage is null) return;
        bool isUiSmoke = string.Equals(Environment.GetEnvironmentVariable("XMUSIC_UI_SMOKE"), "1", StringComparison.Ordinal);
        if (isUiSmoke) return;

        try
        {
            var state = PlaybackRecoveryCodec.Decode(_storage.GetItem(PlaybackRecoveryCodec.StorageKey));
            if (state is null) return;
            var track = state.CurrentTrack;
            if (!string.IsNullOrWhiteSpace(track.LocalPath) && !File.Exists(track.LocalPath))
            {
                _storage.RemoveItem(PlaybackRecoveryCodec.StorageKey);
                return;
            }

            _queue = state.Queue.ToList();
            _planner.SyncQueue(_queue, track.Id);
            var req = _playback.Select(track);
            _pendingResumePositionSec = _settings.SavePlayTime ? state.PositionSec : 0.0;
            _restoredDurationSec = state.DurationSec > 0 ? state.DurationSec : track.DurationSec;

            RebuildQueueRows();
            RefreshFavoriteButtonState();
            SyncAllTrackRowStates();

            DockTrackTitle.Text = track.Name;
            DockTrackSubtitle.Text = track.Singer;
            NowPlayingTitle.Text = track.Name;
            NowPlayingArtist.Text = string.IsNullOrWhiteSpace(track.AlbumName)
                ? track.Singer
                : $"{track.Singer} · {track.AlbumName}";
            UpdateTrackQualityBadges(track, resolvedQuality: !string.IsNullOrWhiteSpace(track.LocalPath) ? Path.GetExtension(track.LocalPath).TrimStart('.') : null);
            _ = UpdateDynamicCoverPaletteAsync(track, req);

            ImageSource? art = (!string.IsNullOrWhiteSpace(track.Img) && Uri.TryCreate(track.Img, UriKind.Absolute, out var uri))
                ? new BitmapImage(uri)
                : null;
            DockCoverImage.Source = art;
            NowPlayingCoverImage.Source = art;
            SyncMiniPlayerState();
            RefreshRadioChannelUi();
            UpdateDesktopLyricsCurrentLine();
            try { _smtc?.UpdateMetadata(track); } catch { }

            string posStr = FormatTime(_pendingResumePositionSec);
            string durStr = FormatTime(_restoredDurationSec);
            NpElapsedText.Text = posStr;
            NpDurationText.Text = durStr;
            double p01 = _restoredDurationSec > 0 ? Math.Clamp(_pendingResumePositionSec / _restoredDurationSec, 0.0, 1.0) : 0.0;
            DockProgressBar.UpdateState(p01, false, !_isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);
            NowPlayingProgressBar.UpdateState(p01, false, _isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);

            if (string.IsNullOrWhiteSpace(track.LocalPath))
            {
                _ = LoadLyricsForTrackAsync(track, req);
            }

            Program.LogInfo("Recovery", $"Restored '{track.Name}' ({track.Source}) at {_pendingResumePositionSec:F1}s / {_restoredDurationSec:F1}s (paused)");
        }
        catch (Exception ex)
        {
            Program.LogCrash("MainWindow.RestorePlaybackRecoveryIfNeeded", ex);
        }
    }

    private void ToggleOrResumePlayback()
    {
        if (_isPlaying)
        {
            _audio.Pause();
            PersistPlaybackRecovery();
            return;
        }
        if (_audio.HasLoadedMedia)
        {
            _audio.Resume();
            return;
        }
        if (_currentTrack is { } restored)
        {
            _ = PlayTrackAsync(restored, startPositionSec: _pendingResumePositionSec);
        }
        else if (_queue.Count > 0)
        {
            _ = PlayTrackAsync(_queue[0]);
        }
    }

    private async Task PlayTrackAsync(MusicTrack track, double startPositionSec = 0.0)
    {
        var prefetched = _preparedNextTrack is { } prep
            && string.Equals(prep.TrackId, track.Id, StringComparison.Ordinal)
            && string.Equals(prep.PreferredQuality, _settings.PlayQuality, StringComparison.OrdinalIgnoreCase)
                ? prep
                : null;
        CancelNextTrackPrefetch();

        var request = _playback.Select(track);
        _pendingResumePositionSec = startPositionSec > 0.5 ? startPositionSec : 0.0;
        _restoredDurationSec = track.DurationSec;
        if (_isPlaying) OnPlaybackStateChanged(false);
        var stopPrevious = _audio.StopPreviousAsync(request);
        _parsedLyrics = ParsedLyrics.Empty;
        _activeLyricIdx = -1;
        _lastDisplayedSec = -1;
        _lastDisplayedDurSec = -1;
        _lyricRows.Clear();
        _lastUiPhase = $"PlayTrack:{track.Source}";
        Program.LogInfo("Play", $"Requesting track '{track.Name}' ({track.Source}/{track.Id}, start={startPositionSec:F1}s)");
        RefreshFavoriteButtonState();
        SyncAllTrackRowStates();

        DockTrackTitle.Text = track.Name;
        DockTrackSubtitle.Text = AppStrings.T($"{track.Singer} · Resolving…", $"{track.Singer} · 解析音源中…");
        NowPlayingTitle.Text = track.Name;
        NowPlayingArtist.Text = string.IsNullOrWhiteSpace(track.AlbumName)
            ? track.Singer
            : $"{track.Singer} · {track.AlbumName}";
        UpdateTrackQualityBadges(track, resolvedQuality: null);
        _ = UpdateDynamicCoverPaletteAsync(track, request);

        ImageSource? art = (!string.IsNullOrWhiteSpace(track.Img) && Uri.TryCreate(track.Img, UriKind.Absolute, out var uri))
            ? new BitmapImage(uri)
            : null;
        DockCoverImage.Source = art;
        NowPlayingCoverImage.Source = art;
        SyncMiniPlayerState();
        RefreshRadioChannelUi();
        UpdateDesktopLyricsCurrentLine();
        PersistPlaybackRecovery();

        try { _smtc?.UpdateMetadata(track); } catch { }

        await stopPrevious;
        if (request.IsCancellationRequested) return;
        string initPosStr = FormatTime(_pendingResumePositionSec);
        string initDurStr = FormatTime(track.DurationSec);
        NpElapsedText.Text = initPosStr;
        NpDurationText.Text = initDurStr;
        double initP01 = track.DurationSec > 0 ? Math.Clamp(_pendingResumePositionSec / track.DurationSec, 0.0, 1.0) : 0.0;
        DockProgressBar.UpdateState(initP01, false, !_isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);
        NowPlayingProgressBar.UpdateState(initP01, false, _isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);

        // Local audio file playback bypasses online SDK URL resolution
        if (!string.IsNullOrWhiteSpace(track.LocalPath) && File.Exists(track.LocalPath))
        {
            DockTrackSubtitle.Text = AppStrings.T($"{track.Singer} · LOCAL", $"{track.Singer} · 本地音频");
            UpdateTrackQualityBadges(track, resolvedQuality: Path.GetExtension(track.LocalPath).TrimStart('.'));
            _audio.PlayLocalFile(track.LocalPath, request, startPositionSec);
            return;
        }

        // Apply memory-cached prefetched lyrics instantly if available, else fetch concurrently
        if (_lyricMemoryCache.TryGetValue(track.Id, out var cachedLyrics))
        {
            ApplyParsedLyricsToUi(cachedLyrics);
        }
        else
        {
            _ = LoadLyricsForTrackAsync(track, request);
        }

        // Instant hit from prefetched next-track cache (disk or shared in-flight download)
        if (prefetched is not null)
        {
            try
            {
                DockTrackSubtitle.Text = $"{track.Singer} · {prefetched.ResolvedQuality.ToUpperInvariant()}";
                UpdateTrackQualityBadges(track, prefetched.ResolvedQuality);
                Program.LogInfo("Prefetch", $"Playing prefetched '{track.Name}' ({prefetched.ResolvedQuality})");
                await _audio.PlayUrlAsync(track.Id, prefetched.ResolvedQuality, prefetched.Url, request, startPositionSec);
                if (!request.IsCancellationRequested && _audio.HasLoadedMedia) return;
            }
            catch (Exception ex)
            {
                if (request.IsCancellationRequested) return;
                Program.LogInfo("Prefetch", $"Prefetched playback fallback for '{track.Name}': {ex.Message}");
            }
        }

        try
        {
            long t0 = Environment.TickCount64;
            var resolved = _userApiPool is not null && _userApiPool.GetSources().Count > 0
                ? await _userApiPool.ResolveWithFailoverAsync(_sdk, track, _settings.PlayQuality, _settings.AutoSwitchApiSource, _settings.AutoSwitchQuality, request)
                : await _sdk.ResolveMusicUrlAsync(track, preferredQuality: _settings.PlayQuality);
            if (request.IsCancellationRequested) return;
            long elapsedMs = Environment.TickCount64 - t0;
            Program.LogInfo("Play", $"Resolved '{track.Name}' via {resolved.ApiName ?? "active"} ({resolved.Quality}) in {elapsedMs}ms");
            DockTrackSubtitle.Text = $"{track.Singer} · {resolved.Quality.ToUpperInvariant()}";
            UpdateTrackQualityBadges(track, resolved.Quality);
            await _audio.PlayUrlAsync(track.Id, resolved.Quality, resolved.Url, request, startPositionSec);
        }
        catch (Exception ex)
        {
            if (request.IsCancellationRequested) return;
            bool missingSource = string.IsNullOrEmpty(_loadedSourceName)
                || ex.GetType().Name.Contains("UserApiNotReady", StringComparison.OrdinalIgnoreCase);
            if (missingSource)
            {
                Program.LogInfo("Play", $"Skipped online resolve for '{track.Name}': no active custom source");
            }
            else
            {
                Program.LogCrash("PlayTrackAsync", ex);
            }
            DockTrackSubtitle.Text = track.Singer;
            ShowToast(missingSource
                ? AppStrings.T("Load a custom music source in Settings to play online tracks", "请在「设置」中加载自定义音源以播放在线歌曲")
                : AppStrings.T($"Failed to resolve track: {ex.Message}", $"音源解析失败：{ex.Message}"), durationSec: 4.5);
        }
    }

    private void UpdateTrackQualityBadges(MusicTrack track, string? resolvedQuality)
    {
        string qRaw = (resolvedQuality ?? track.BestQualityBadge?.Text ?? string.Empty).Trim().ToLowerInvariant();
        string shortBadge = qRaw switch
        {
            "flac24bit" or "hr" => "HR",
            "flac" or "wav" or "alac" or "sq" => "SQ",
            "320k" or "hq" => "HQ",
            "128k" => "SD",
            _ => track.BestQualityBadge?.Text ?? (qRaw.Length > 0 ? qRaw.ToUpperInvariant() : string.Empty),
        };

        if (!string.IsNullOrEmpty(shortBadge))
        {
            DockQualityBadgeText.Text = shortBadge;
            DockQualityBadge.Visibility = Visibility.Visible;
        }
        else
        {
            DockQualityBadge.Visibility = Visibility.Collapsed;
        }

        string plat = PlatformSources.DisplayName(track.Source, AppStrings.IsChinese).ToUpperInvariant();
        string longQuality = qRaw switch
        {
            "flac24bit" or "hr" => "HI-RES 24-BIT FLAC",
            "flac" or "sq" => "LOSSLESS FLAC",
            "wav" => "LOSSLESS WAV",
            "320k" or "hq" => "320 KBPS HQ",
            "128k" => "128 KBPS",
            _ => string.IsNullOrEmpty(shortBadge) ? "XMUSIC AUDIO" : shortBadge,
        };
        NpQualityPillText.Text = $"{plat} · {longQuality}";
    }

    private static string ArtworkCacheDir => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Xmusic",
        "ArtworkCache"
    );

    private async Task UpdateDynamicCoverPaletteAsync(MusicTrack track, CancellationToken ct)
    {
        var seed = XmusicThemeSeeds.Find(_settings.ThemeSeedId);
        var fallback = new RgbByte(seed.R, seed.G, seed.B);

        if (!_settings.DynamicCoverColor || string.IsNullOrWhiteSpace(track.Img))
        {
            _activeCoverPalette = null;
            ApplyCoverOrSeedAtmosphere(CoverPaletteCalculator.FromSeed(fallback), overrideAccent: fallback);
            return;
        }

        try
        {
            string? cachedFile = await CoverPaletteCalculator.FetchCachedCoverFileAsync(track.Img, ArtworkCacheDir, ct);
            if (ct.IsCancellationRequested) return;
            if (string.IsNullOrEmpty(cachedFile))
            {
                _activeCoverPalette = null;
                ApplyCoverOrSeedAtmosphere(CoverPaletteCalculator.FromSeed(fallback), overrideAccent: fallback);
                return;
            }

            var device = Microsoft.Graphics.Canvas.CanvasDevice.GetSharedDevice();
            using var bitmap = await Microsoft.Graphics.Canvas.CanvasBitmap.LoadAsync(device, cachedFile);
            if (ct.IsCancellationRequested) return;

            using var rt = new Microsoft.Graphics.Canvas.CanvasRenderTarget(device, 32, 32, 96f);
            using (var ds = rt.CreateDrawingSession())
            {
                ds.DrawImage(bitmap, new Rect(0, 0, 32, 32));
            }
            byte[] pixels = rt.GetPixelBytes();
            var extracted = CoverPaletteCalculator.FromBgraPixels(pixels, fallback);
            if (ct.IsCancellationRequested) return;

            _activeCoverPalette = extracted;
            ApplyCoverOrSeedAtmosphere(extracted);
        }
        catch
        {
            if (!ct.IsCancellationRequested)
            {
                _activeCoverPalette = null;
                ApplyCoverOrSeedAtmosphere(CoverPaletteCalculator.FromSeed(fallback), overrideAccent: fallback);
            }
        }
    }

    private void ApplyCoverOrSeedAtmosphere(FluidOrbPalette palette, RgbByte? overrideAccent = null)
    {
        var accentRgb = overrideAccent ?? palette.Accent;
        FluidBg?.SetPalette(palette);
        ApplyEffectiveAccentColor(accentRgb);
        if (AmbientGlowTopStop is null || AmbientGlowBottomStop is null || DockProgressBar is null) return;
        bool lightTheme = RootGrid.ActualTheme == ElementTheme.Light;
        var readable = CoverPaletteCalculator.AdjustForThemeReadability(accentRgb, lightTheme);
        AmbientGlowTopStop.Color = Color.FromArgb(
            lightTheme ? (byte)0x20 : (byte)0x2E,
            readable.R,
            readable.G,
            readable.B
        );
        AmbientGlowBottomStop.Color = Color.FromArgb(0, readable.R, readable.G, readable.B);
        ApplyThemeAwareProgressColors();
    }

    private void ApplyParsedLyricsToUi(ParsedLyrics parsed)
    {
        _parsedLyrics = parsed;
        _activeLyricIdx = -1;
        _lyricRows.Clear();
        for (int i = 0; i < parsed.Lines.Count; i++)
        {
            var vm = new LyricLineVm(parsed.Lines[i], _settings.ShowLyricTranslation);
            vm.SetDistanceTier(Math.Min(4, i + 1));
            _lyricRows.Add(vm);
        }
    }

    private async Task LoadLyricsForTrackAsync(MusicTrack track, CancellationToken ct)
    {
        try
        {
            var info = await _sdk.GetLyricAsync(track);
            if (ct.IsCancellationRequested) return;
            var parsed = LyricEngine.Parse(info);
            if (parsed.Lines.Count > 0) StoreCachedLyrics(track.Id, parsed);
            ApplyParsedLyricsToUi(parsed);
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
        FluidBg.SetState(_isNowPlayingOpen && _settings.DynamicBg, playing);

        if (playing)
        {
            _pendingResumePositionSec = 0.0;
            _lastStatsTickMs = Environment.TickCount64;
            _tickTimer.Start();
            ScheduleNextTrackPrefetch();
        }
        else
        {
            _tickTimer.Stop();
            PersistPlaybackRecovery();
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
            if (nowMs - _lastRecoverySaveMs >= 10_000)
            {
                PersistPlaybackRecovery();
            }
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
            if (_isNowPlayingOpen)
            {
                NpElapsedText.Text = FormatTime(pos);
                NpDurationText.Text = FormatTime(dur);
            }
        }

        if (_parsedLyrics.Lines.Count > 0)
        {
            int posMs = (int)(pos * 1000);
            int nextIdx = LyricEngine.ActiveLineIndex(_parsedLyrics, posMs);
            if (nextIdx != _activeLyricIdx)
            {
                _activeLyricIdx = nextIdx;
                for (int i = 0; i < _lyricRows.Count; i++)
                {
                    int dist = nextIdx < 0 ? Math.Min(4, i + 1) : Math.Abs(i - nextIdx);
                    _lyricRows[i].SetDistanceTier(dist);
                }

                if (_activeLyricIdx >= 0 && _activeLyricIdx < _lyricRows.Count)
                {
                    var activeVm = _lyricRows[_activeLyricIdx];
                    DockTrackSubtitle.Text = activeVm.Text;
                    UpdateDesktopLyricsCurrentLine();
                    if (_isNowPlayingOpen)
                    {
                        CenterLyricLineInViewport(_activeLyricIdx);
                    }
                }
            }

            if (_isNowPlayingOpen && _activeLyricIdx >= 0 && _activeLyricIdx < _lyricRows.Count)
            {
                _lyricRows[_activeLyricIdx].UpdateWordProgress(posMs, _parsedLyrics.OffsetMs);
            }
        }
        _lastUiPhase = "Idle";
    }

    private void CenterLyricLineInViewport(int activeIndex)
    {
        if (activeIndex < 0 || activeIndex >= _lyricRows.Count) return;
        try
        {
            if (FindDescendantScrollViewer(LyricListView) is { } sv && sv.ViewportHeight > 80)
            {
                if (LyricListView.ContainerFromIndex(activeIndex) is UIElement container)
                {
                    var pt = container.TransformToVisual(LyricListView).TransformPoint(new Point(0, 0));
                    double targetOffset = Math.Max(0.0, sv.VerticalOffset + pt.Y - sv.ViewportHeight * 0.38);
                    sv.ChangeView(null, targetOffset, null, disableAnimation: Motion.IsReduced);
                    return;
                }
            }
            LyricListView.ScrollIntoView(_lyricRows[activeIndex], ScrollIntoViewAlignment.Default);
        }
        catch
        {
            try { LyricListView.ScrollIntoView(_lyricRows[activeIndex], ScrollIntoViewAlignment.Default); } catch { }
        }
    }

    private static ScrollViewer? FindDescendantScrollViewer(DependencyObject root)
    {
        int count = VisualTreeHelper.GetChildrenCount(root);
        for (int i = 0; i < count; i++)
        {
            var child = VisualTreeHelper.GetChild(root, i);
            if (child is ScrollViewer sv) return sv;
            if (FindDescendantScrollViewer(child) is { } nested) return nested;
        }
        return null;
    }

    private void OnDockProgressHoverPreview(bool active, double ratio01, double localX)
    {
        double dur = _audio.HasLoadedMedia && _audio.DurationSeconds > 0
            ? _audio.DurationSeconds
            : (_restoredDurationSec > 0 ? _restoredDurationSec : (_currentTrack?.DurationSec ?? 0));
        if (!active || dur <= 0.5)
        {
            DockHoverTimePill.Visibility = Visibility.Collapsed;
            return;
        }

        double previewSec = Math.Clamp(ratio01, 0.0, 1.0) * dur;
        DockHoverTimeText.Text = $"{FormatTime(previewSec)} / {FormatTime(dur)}";
        double hostW = DockHostGrid.ActualWidth > 0 ? DockHostGrid.ActualWidth : DockHostGrid.Width;
        double pillW = DockHoverTimePill.ActualWidth > 20 ? DockHoverTimePill.ActualWidth : 88;
        // DockProgressBar sits inset by 33px (13px dock padding + 20px bar margin)
        double targetLeft = Math.Clamp(33.0 + localX - pillW * 0.5, 10.0, Math.Max(10.0, hostW - pillW - 10.0));
        DockHoverTimePill.Margin = new Thickness(targetLeft, -24, 0, 0);
        DockHoverTimePill.Visibility = Visibility.Visible;
    }

    private void OnSeekProgress01(double p01)
    {
        if (_audio.HasLoadedMedia)
        {
            double dur = _audio.DurationSeconds;
            if (dur > 0)
            {
                Program.LogInfo("Play", $"Seek -> {p01 * dur:F1}s / {dur:F1}s");
                _audio.Seek(p01 * dur);
                PersistPlaybackRecovery();
            }
        }
        else if (_currentTrack is not null && _restoredDurationSec > 0)
        {
            _pendingResumePositionSec = Math.Clamp(p01, 0.0, 1.0) * _restoredDurationSec;
            string posStr = FormatTime(_pendingResumePositionSec);
            string durStr = FormatTime(_restoredDurationSec);
            NpElapsedText.Text = posStr;
            NpDurationText.Text = durStr;
            DockProgressBar.UpdateState(p01, false, !_isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);
            NowPlayingProgressBar.UpdateState(p01, false, _isNowPlayingOpen, ReadOnlySpan<float>.Empty, 0f);
            PersistPlaybackRecovery();
        }
    }

    private void OnLyricLineClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is LyricLineVm vm)
        {
            _audio.Seek(vm.Line.TimeMs / 1000.0);
        }
    }

    private void OnTogglePlayClick(object sender, RoutedEventArgs e) => ToggleOrResumePlayback();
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
        if (_isPlaying) ScheduleNextTrackPrefetch();
    }

    private void ApplyVolumePercent(double rawPercent, bool persist)
    {
        double clamped = Math.Clamp(Math.Round(rawPercent), 0, 100);
        if (clamped > 0) _lastNonZeroVolume = clamped;
        _isSyncingVolume = true;
        try
        {
            _audio.SetVolume((float)(clamped / 100.0));
            if (VolumeSlider is not null && Math.Abs(VolumeSlider.Value - clamped) > 0.1) VolumeSlider.Value = clamped;

            string pctText = $"{(int)clamped}%";
            if (VolumePercentText is not null) VolumePercentText.Text = pctText;

            string glyph = clamped <= 0.5
                ? "\uE74F"
                : (clamped < 35 ? "\uE993" : (clamped < 70 ? "\uE994" : "\uE995"));
            if (DockVolumeIcon is not null) DockVolumeIcon.Glyph = glyph;
            if (DockMuteIcon is not null) DockMuteIcon.Glyph = glyph;
        }
        finally
        {
            _isSyncingVolume = false;
        }

        if (persist && _settings.WinVolumePercent != (int)clamped)
        {
            _settings = _settings with { WinVolumePercent = (int)clamped };
            SaveAppSettings(markSyncDirty: false);
        }
    }

    private void OnToggleMuteClick(object sender, RoutedEventArgs e)
    {
        double current = VolumeSlider?.Value ?? 85;
        double target = current > 0.5 ? 0 : Math.Max(15, _lastNonZeroVolume);
        ApplyVolumePercent(target, persist: true);
    }

    private void OnVolumeChanged(object sender, Microsoft.UI.Xaml.Controls.Primitives.RangeBaseValueChangedEventArgs e)
    {
        if (_isSyncingVolume) return;
        ApplyVolumePercent(e.NewValue, persist: true);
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
            SettingsTabAboutDot.Visibility = hasUpdate ? Visibility.Visible : Visibility.Collapsed;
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
        FluidBg.SetState(_isNowPlayingOpen && _settings.DynamicBg, _isPlaying);

        Motion.AnimateOpacity(NowPlayingOverlay, _isNowPlayingOpen ? 1f : 0f, durationMs: _isNowPlayingOpen ? 145 : 175);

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
        float openTargetScale = _isPlaying ? 1f : Motion.Scale(0.95f);

        if (_isNowPlayingOpen)
        {
            Motion.AnimateCoverFlight(
                NowPlayingCover,
                fromScale: collapsedScale,
                toScale: openTargetScale,
                fromOffset: new Vector3(dx, dy, 0f),
                toOffset: Vector3.Zero,
                durationMs: Motion.CoverOpenDurationMs
            );

            AnimateContentBlock(NowPlayingMeta, show: true, order: 0);
            AnimateContentBlock(NowPlayingLyrics, show: true, order: 1);
            if (_activeLyricIdx >= 0 && _activeLyricIdx < _lyricRows.Count)
            {
                CenterLyricLineInViewport(_activeLyricIdx);
            }
        }
        else
        {
            AnimateContentBlock(NowPlayingMeta, show: false, order: 0);
            AnimateContentBlock(NowPlayingLyrics, show: false, order: 1);

            int closeMs = Motion.CoverCloseDurationMs;
            Motion.AnimateCoverFlight(
                NowPlayingCover,
                fromScale: openTargetScale,
                toScale: collapsedScale,
                fromOffset: Vector3.Zero,
                toOffset: new Vector3(dx, dy, 0f),
                durationMs: closeMs
            );

            await Task.Delay(Math.Max(90, closeMs + 15));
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
                visual.Properties.InsertVector3("Translation", new Vector3(0f, 8f, 0f));
            }
            int delayMs = order * 12;
            Motion.AnimateOpacity(block, 1f, durationMs: 110, delayMs: delayMs);
            Motion.AnimateTranslation(block, Vector3.Zero, Motion.ContentIn, TimeSpan.FromMilliseconds(delayMs));
        }
        else
        {
            Motion.AnimateOpacity(block, 0f, durationMs: 120);
            Motion.AnimateTranslation(block, new Vector3(0f, 10f, 0f), Motion.CoverClose);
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
