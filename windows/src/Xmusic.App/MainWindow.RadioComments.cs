using System.Collections.ObjectModel;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Xmusic.App.Localization;
using Xmusic.App.Models;
using Xmusic.Core.Models;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Radio;
using Xmusic.Core.Sync;

namespace Xmusic.App;

public sealed partial class MainWindow
{
    private UserApiPoolRepository? _userApiPool;
    private TasteProfileStore? _tasteProfile;
    private PrivateRadioEngine? _radioEngine;
    private string? _activeRadioGenre;
    private bool _commentsHotMode = true;

    private readonly ObservableCollection<CustomSourceRowVm> _customSourceRows = [];
    private readonly ObservableCollection<RadioTrackRowVm> _radioRows = [];
    private readonly ObservableCollection<CommentRowVm> _commentRows = [];

    private void InitializeM2BFeatures()
    {
        CustomSourcesList.ItemsSource = _customSourceRows;
        RadioTracksList.ItemsSource = _radioRows;
        CommentsListView.ItemsSource = _commentRows;

        if (_storage is null || _playlists is null || _stats is null) return;

        _userApiPool = new UserApiPoolRepository(_storage);
        _tasteProfile = new TasteProfileStore(_storage);
        _radioEngine = new PrivateRadioEngine(_tasteProfile, _playlists, _stats);

        _userApiPool.SourcesChanged += () => DispatcherQueue.TryEnqueue(RefreshCustomSourcesUi);
        AutoFailoverToggle.IsOn = _settings.AutoSwitchApiSource;
        RefreshCustomSourcesUi();
        _ = LoadAllSavedPoolSourcesAsync();
    }

    private async Task LoadAllSavedPoolSourcesAsync()
    {
        if (_userApiPool is null) return;
        var sources = _userApiPool.GetSources();
        string activeId = _userApiPool.ActiveId;
        int loadedCount = 0;

        foreach (var src in sources)
        {
            if (!src.Enabled || string.IsNullOrWhiteSpace(src.Script)) continue;
            try
            {
                string name = await Task.Run(() => _sdk.LoadCustomSourceById(src.Id, src.Name, src.Script, src.Id == activeId));
                if (src.Id == activeId) _loadedSourceName = name;
                loadedCount++;
            }
            catch (Exception ex)
            {
                Program.LogCrash($"LoadSavedPoolSource:{src.Name}", ex);
            }
        }

        if (loadedCount > 0)
        {
            CustomSourceStatusText.Text = AppStrings.T(
                $"Active: {_loadedSourceName ?? sources[0].Name} ({loadedCount} sources in pool)",
                $"当前主源：{_loadedSourceName ?? sources[0].Name}（池内共 {loadedCount} 个音源）"
            );
        }
    }

    private void RefreshCustomSourcesUi()
    {
        if (_userApiPool is null) return;
        string active = _userApiPool.ActiveId;
        _customSourceRows.Clear();
        foreach (var s in _userApiPool.GetSources())
        {
            bool cooled = _userApiPool.Health.IsCooledDown(s.Id);
            _customSourceRows.Add(new CustomSourceRowVm(s.Id, s.Name, s.Id == active, cooled));
        }
    }

    private void OnAutoFailoverToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { AutoSwitchApiSource = AutoFailoverToggle.IsOn };
        SaveAppSettings();
    }

    private void OnCustomSourceSelected(object sender, SelectionChangedEventArgs e)
    {
        if (_userApiPool is null || CustomSourcesList.SelectedItem is not CustomSourceRowVm vm) return;
        if (_userApiPool.SetActive(vm.Id))
        {
            _sdk.SetActiveCustomSource(vm.Id);
            _loadedSourceName = vm.Name;
            RefreshCustomSourcesUi();
            ShowToast(AppStrings.T($"Switched active source: {vm.Name}", $"已切换主音源：{vm.Name}"));
        }
    }

    private void OnRemoveCustomSourceClick(object sender, RoutedEventArgs e)
    {
        if (_userApiPool is null || CustomSourcesList.SelectedItem is not CustomSourceRowVm vm) return;
        _sdk.UnloadCustomSourceById(vm.Id);
        _userApiPool.Remove(vm.Id);
        _syncClient?.MarkModuleDirty(SyncModules.UserApis);
        RefreshCustomSourcesUi();
        ShowToast(AppStrings.T($"Removed source: {vm.Name}", $"已移除音源：{vm.Name}"));
    }

    // MARK: - Private Radio

    private async void OnNavPrivateRadioClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavPrivateRadioBtn);
        ShowPage(PrivateRadioPage);
        RefreshRadioGenrePillStyles();
        if (_radioRows.Count == 0)
        {
            await RefreshPrivateRadioAsync(_activeRadioGenre);
        }
    }

    private async void OnRadioRefreshClick(object sender, RoutedEventArgs e) =>
        await RefreshPrivateRadioAsync(_activeRadioGenre);

    private async void OnRadioGenreClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn && btn.Tag is string genreId)
        {
            _activeRadioGenre = genreId;
            RefreshRadioGenrePillStyles();
            _tasteProfile?.SetSeedGenres([genreId]);
            await RefreshPrivateRadioAsync(genreId);
        }
    }

    private void RefreshRadioGenrePillStyles()
    {
        var accent = Application.Current.Resources["AccentButtonStyle"] as Style;
        var normal = Application.Current.Resources["DefaultButtonStyle"] as Style;
        RadioGenreMandopopBtn.Style = _activeRadioGenre == "mandopop" ? accent : normal;
        RadioGenreWesternBtn.Style = _activeRadioGenre == "western" ? accent : normal;
        RadioGenreRockBtn.Style = _activeRadioGenre == "rock" ? accent : normal;
        RadioGenreFolkBtn.Style = _activeRadioGenre == "folk" ? accent : normal;
        RadioGenreAcgBtn.Style = _activeRadioGenre == "acg" ? accent : normal;
        RadioGenreChillBtn.Style = _activeRadioGenre == "light" ? accent : normal;
    }

    private async Task RefreshPrivateRadioAsync(string? genreId)
    {
        if (_radioEngine is null) return;
        RadioSpinner.IsActive = true;
        RadioSpinner.Visibility = Visibility.Visible;
        try
        {
            var batch = await _radioEngine.GenerateBatchAsync(_sdk, genreId, targetCount: 24);
            _radioRows.Clear();
            for (int i = 0; i < batch.Count; i++)
            {
                var c = batch[i];
                _radioRows.Add(new RadioTrackRowVm(i + 1, c.Track, AppStrings.IsChinese ? c.ReasonZh : c.ReasonEn));
            }
            RadioPageSubtitle.Text = AppStrings.T(
                $"{batch.Count} personalized recommendations ready",
                $"已为你生成 {batch.Count} 首私人电台推荐"
            );
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Radio refresh failed: {ex.Message}", $"私人电台刷新失败：{ex.Message}"));
        }
        finally
        {
            RadioSpinner.IsActive = false;
            RadioSpinner.Visibility = Visibility.Collapsed;
        }
    }

    private void OnRadioTrackClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is RadioTrackRowVm row)
        {
            SetQueueAndPlay(_radioRows.Select(r => r.Track).ToList(), row.Track);
        }
    }

    private void OnRadioDislikeCurrentClick(object sender, RoutedEventArgs e)
    {
        if (_currentTrack is null || _tasteProfile is null)
        {
            ShowToast(AppStrings.T("Play a track first to dislike it", "请先播放歌曲"));
            return;
        }
        _tasteProfile.DislikeTrack(_currentTrack);
        _syncClient?.MarkModuleDirty(SyncModules.DislikeRules);
        ShowToast(AppStrings.T($"Disliked '{_currentTrack.Name}', skipping…", $"已标记不喜欢「{_currentTrack.Name}」，正在切歌…"));
        PlayNextManual();
    }

    // MARK: - Track Comments Drawer

    private async void OnToggleCommentsClick(object sender, RoutedEventArgs e)
    {
        bool show = CommentsCard.Visibility != Visibility.Visible;
        if (show) QueueCard.Visibility = Visibility.Collapsed;
        CommentsCard.Visibility = show ? Visibility.Visible : Visibility.Collapsed;
        if (show)
        {
            await LoadCommentsForCurrentTrackAsync(_commentsHotMode);
        }
    }

    private async void OnCommentsHotClick(object sender, RoutedEventArgs e)
    {
        _commentsHotMode = true;
        RefreshCommentsTabStyles();
        await LoadCommentsForCurrentTrackAsync(hot: true);
    }

    private async void OnCommentsLatestClick(object sender, RoutedEventArgs e)
    {
        _commentsHotMode = false;
        RefreshCommentsTabStyles();
        await LoadCommentsForCurrentTrackAsync(hot: false);
    }

    private void RefreshCommentsTabStyles()
    {
        var accent = Application.Current.Resources["AccentButtonStyle"] as Style;
        var normal = Application.Current.Resources["DefaultButtonStyle"] as Style;
        CommentsHotBtn.Style = _commentsHotMode ? accent : normal;
        CommentsLatestBtn.Style = !_commentsHotMode ? accent : normal;
    }

    private async Task LoadCommentsForCurrentTrackAsync(bool hot)
    {
        RefreshCommentsTabStyles();
        _commentRows.Clear();
        if (_currentTrack is null || _currentTrack.Source == "local")
        {
            CommentsCardTitle.Text = AppStrings.T("Comments (play an online track)", "歌曲评论（请先播放在线歌曲）");
            return;
        }

        CommentsCardTitle.Text = AppStrings.T(
            $"Comments · {_currentTrack.Name}",
            $"评论 · {_currentTrack.Name}"
        );
        CommentsSpinner.IsActive = true;
        CommentsSpinner.Visibility = Visibility.Visible;
        try
        {
            var page = await _sdk.GetCommentsAsync(_currentTrack, hot: hot, page: 1, limit: 25);
            foreach (var c in page.Comments)
            {
                _commentRows.Add(new CommentRowVm(c));
            }
            if (_commentRows.Count == 0)
            {
                _commentRows.Add(new CommentRowVm(new CommentItem("empty", "Xmusic", AppStrings.T("No comments found for this track.", "暂无评论。"), "", 0)));
            }
        }
        catch (Exception ex)
        {
            _commentRows.Add(new CommentRowVm(new CommentItem("err", "Xmusic", AppStrings.T($"Failed to load comments: {ex.Message}", $"评论加载失败：{ex.Message}"), "", 0)));
        }
        finally
        {
            CommentsSpinner.IsActive = false;
            CommentsSpinner.Visibility = Visibility.Collapsed;
        }
    }
}
