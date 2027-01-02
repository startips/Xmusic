using System.Collections.ObjectModel;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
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
    private readonly SemaphoreSlim _sourceOperations = new(1, 1);
    private readonly HashSet<string> _failedSources = new(StringComparer.Ordinal);
    private bool _refreshingSources;
    private bool _sourceOperationBusy;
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

        _tasteProfile = new TasteProfileStore(_storage);
        if (_syncClient is not null)
        {
            _syncClient.DislikeRulesReceived += _tasteProfile.ApplyRules;
            _tasteProfile.LocalRulesMutated += () => _syncClient.MarkModuleDirty(SyncModules.DislikeRules);
        }
        _radioEngine = new PrivateRadioEngine(_tasteProfile, _playlists, _stats);

        RefreshCustomSourcesUi();
    }

    private async Task RunSourceOperationAsync(Func<Task> action)
    {
        await _sourceOperations.WaitAsync();
        try
        {
            if (_lifetimeCts.IsCancellationRequested) return;
            _sourceOperationBusy = true;
            UpdateCustomSourceButtonsState();
            await action();
        }
        catch (Exception ex)
        {
            if (!_lifetimeCts.IsCancellationRequested)
                CustomSourceStatusText.Text = AppStrings.T($"Source failed: {ex.Message}", $"音源加载失败：{ex.Message}");
        }
        finally
        {
            _sourceOperationBusy = false;
            try
            {
                if (!_lifetimeCts.IsCancellationRequested)
                {
                    RefreshCustomSourcesUi();
                }
            }
            finally { _sourceOperations.Release(); }
        }
    }

    private async Task LoadAllSavedPoolSourcesAsync()
    {
        if (_userApiPool is null) return;
        var sources = _userApiPool.GetSources();
        string activeId = _userApiPool.ActiveId;
        _failedSources.Clear();
        foreach (string oldId in _sdk.LoadedCustomSourceIds)
        {
            if (!sources.Any(s => s.Enabled && s.Id == oldId))
                await Task.Run(() => _sdk.UnloadCustomSourceById(oldId));
        }

        foreach (var src in sources.OrderByDescending(s => s.Id == activeId))
        {
            if (_lifetimeCts.IsCancellationRequested) return;
            if (!src.Enabled || string.IsNullOrWhiteSpace(src.Script)) continue;
            try
            {
                bool activate = src.Id == activeId || (_sdk.ActiveCustomSourceId is null && _settings.AutoSwitchApiSource);
                await Task.Run(() => _sdk.LoadCustomSourceById(src.Id, src.Name, src.Script, activate));
                _userApiPool.Health.Reset(src.Id);
            }
            catch (Exception)
            {
                _failedSources.Add(src.Id);
                _userApiPool.Health.RecordFailure(src.Id, "", isInitFailure: true);
            }
        }

        if (_lifetimeCts.IsCancellationRequested) return;
        var active = sources.FirstOrDefault(s => s.Id == _sdk.ActiveCustomSourceId);
        _loadedSourceName = active?.Name;
        RefreshTitleBarAudioBadge();
        if (CustomSourceUrlBox.FocusState == FocusState.Unfocused) CustomSourceUrlBox.Text = active?.SourceUrl ?? "";
        bool activeUpdateFailed = active is not null && _failedSources.Contains(active.Id);
        CustomSourceStatusText.Text = active is null
            ? AppStrings.T("No active source", "暂无可用音源")
            : activeUpdateFailed
                ? AppStrings.T($"Active: {active.Name} (update failed, keeping previous)", $"当前主源：{active.Name}（更新失败，沿用旧版）")
                : AppStrings.T($"Active: {active.Name}", $"当前主源：{active.Name}");
        int otherFailed = _failedSources.Count - (activeUpdateFailed ? 1 : 0);
        if (otherFailed > 0) CustomSourceStatusText.Text += AppStrings.T(
            $" · {otherFailed} failed to load", $" · {otherFailed} 个音源加载失败");
    }

    private void RefreshCustomSourcesUi()
    {
        if (_userApiPool is null) return;
        _refreshingSources = true;
        try
        {
            string? selected = (CustomSourcesList.SelectedItem as CustomSourceRowVm)?.Id;
            _customSourceRows.Clear();
            foreach (var s in _userApiPool.GetSources())
            {
                bool cooled = _userApiPool.Health.IsCooledDown(s.Id);
                _customSourceRows.Add(new CustomSourceRowVm(s.Id, s.Name, s.Id == _sdk.ActiveCustomSourceId,
                    cooled, _failedSources.Contains(s.Id)));
            }
            if (selected is not null) CustomSourcesList.SelectedItem = _customSourceRows.FirstOrDefault(s => s.Id == selected);
        }
        finally
        {
            _refreshingSources = false;
        }
        UpdateCustomSourceButtonsState();
    }

    private void UpdateCustomSourceButtonsState()
    {
        if (_sourceOperationBusy)
        {
            CustomSourcesList.IsEnabled = LoadCustomSourceBtn.IsEnabled = ActivateCustomSourceBtn.IsEnabled = RemoveCustomSourceBtn.IsEnabled = false;
            return;
        }
        CustomSourcesList.IsEnabled = LoadCustomSourceBtn.IsEnabled = true;
        var selected = CustomSourcesList.SelectedItem as CustomSourceRowVm;
        RemoveCustomSourceBtn.IsEnabled = selected is not null;
        ActivateCustomSourceBtn.IsEnabled = selected is not null
            && (selected.Id != _sdk.ActiveCustomSourceId || _failedSources.Contains(selected.Id));
    }

    private void OnAutoFailoverToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { AutoSwitchApiSource = AutoFailoverToggle.IsOn };
        SaveAppSettings();
    }

    private void OnCustomSourceSelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (!_refreshingSources) UpdateCustomSourceButtonsState();
    }

    private async void OnActivateCustomSourceClick(object sender, RoutedEventArgs e) =>
        await ActivateSelectedCustomSourceAsync();

    private async void OnCustomSourceDoubleTapped(object sender, DoubleTappedRoutedEventArgs e) =>
        await ActivateSelectedCustomSourceAsync();

    private async Task ActivateSelectedCustomSourceAsync()
    {
        if (_refreshingSources || _userApiPool is null || CustomSourcesList.SelectedItem is not CustomSourceRowVm vm) return;
        await RunSourceOperationAsync(async () =>
        {
            var src = _userApiPool.GetSources().FirstOrDefault(s => s.Id == vm.Id && s.Enabled);
            if (src is null) return;
            try
            {
                await Task.Run(() => _sdk.LoadCustomSourceById(src.Id, src.Name, src.Script, true));
            }
            catch
            {
                _failedSources.Add(src.Id);
                throw;
            }
            if (_lifetimeCts.IsCancellationRequested) return;
            if (!_userApiPool.SetActive(src.Id))
            {
                await Task.Run(() => _sdk.UnloadCustomSourceById(src.Id));
                await LoadAllSavedPoolSourcesAsync();
                return;
            }
            _failedSources.Remove(src.Id);
            _userApiPool.Health.Reset(src.Id);
            ShowActiveSource(src);
            ShowToast(AppStrings.T($"Switched active source: {vm.Name}", $"已切换主音源：{vm.Name}"));
        });
    }

    private async void OnRemoveCustomSourceClick(object sender, RoutedEventArgs e)
    {
        if (_userApiPool is null || CustomSourcesList.SelectedItem is not CustomSourceRowVm vm) return;
        await RunSourceOperationAsync(async () =>
        {
            if (!_userApiPool.Remove(vm.Id)) return;
            await LoadAllSavedPoolSourcesAsync();
            if (_lifetimeCts.IsCancellationRequested) return;
            SaveActiveSourcePreference();
            ShowToast(AppStrings.T($"Removed source: {vm.Name}", $"已移除音源：{vm.Name}"));
        });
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
        SetPillActive(RadioGenreMandopopBtn, _activeRadioGenre == "mandopop");
        SetPillActive(RadioGenreWesternBtn, _activeRadioGenre == "western");
        SetPillActive(RadioGenreRockBtn, _activeRadioGenre == "rock");
        SetPillActive(RadioGenreFolkBtn, _activeRadioGenre == "folk");
        SetPillActive(RadioGenreAcgBtn, _activeRadioGenre == "acg");
        SetPillActive(RadioGenreChillBtn, _activeRadioGenre == "light");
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
        SetPillActive(CommentsHotBtn, _commentsHotMode);
        SetPillActive(CommentsLatestBtn, !_commentsHotMode);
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
