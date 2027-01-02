using System.Collections.ObjectModel;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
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
    private string _activeRadioGenre = string.Empty; // "" = personalized roam
    private bool _commentsHotMode = true;

    private readonly ObservableCollection<CustomSourceRowVm> _customSourceRows = [];
    private readonly ObservableCollection<CommentRowVm> _commentRows = [];

    private void InitializeM2BFeatures()
    {
        CustomSourcesList.ItemsSource = _customSourceRows;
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
        RefreshRadioChannelUi();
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
                _customSourceRows.Add(new CustomSourceRowVm(
                    s.Id,
                    s.Name,
                    s.Id == _sdk.ActiveCustomSourceId,
                    cooled,
                    _failedSources.Contains(s.Id),
                    s.Version,
                    s.SourceUrl));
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
            CustomSourcesList.IsEnabled = LoadCustomSourceBtn.IsEnabled = ImportLocalSourceBtn.IsEnabled = RefreshCustomSourcesBtn.IsEnabled = ActivateCustomSourceBtn.IsEnabled = RemoveCustomSourceBtn.IsEnabled = false;
            CustomSourcesSpinner.IsActive = true;
            CustomSourcesSpinner.Visibility = Visibility.Visible;
            return;
        }
        CustomSourcesSpinner.IsActive = false;
        CustomSourcesSpinner.Visibility = Visibility.Collapsed;
        CustomSourcesList.IsEnabled = LoadCustomSourceBtn.IsEnabled = ImportLocalSourceBtn.IsEnabled = true;
        bool hasSubscribed = _userApiPool?.GetSources().Any(s => !string.IsNullOrWhiteSpace(s.SourceUrl)) == true;
        RefreshCustomSourcesBtn.IsEnabled = hasSubscribed;
        var selected = CustomSourcesList.SelectedItem as CustomSourceRowVm;
        RemoveCustomSourceBtn.IsEnabled = selected is not null;
        ActivateCustomSourceBtn.IsEnabled = selected is not null
            && (selected.Id != _sdk.ActiveCustomSourceId || _failedSources.Contains(selected.Id));
    }

    private void OnAutoFailoverToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { AutoSwitchApiSource = AutoFailoverToggle.IsOn };
        Program.LogInfo("UserApi", $"Auto-failover toggled -> {_settings.AutoSwitchApiSource}");
        SaveAppSettings();
    }

    private void OnAutoSwitchQualityToggled(object sender, RoutedEventArgs e)
    {
        if (_isSyncingSettingsControls) return;
        _settings = _settings with { AutoSwitchQuality = AutoSwitchQualityToggle.IsOn };
        Program.LogInfo("UserApi", $"Auto quality fallback toggled -> {_settings.AutoSwitchQuality}");
        SaveAppSettings();
    }

    private async void OnRefreshCustomSourcesClick(object sender, RoutedEventArgs e)
    {
        await RunSourceOperationAsync(() => RefreshSubscribedSourcesCoreAsync(userInitiated: true));
    }

    private void StartBackgroundSubscribedSourceRefreshIfNeeded()
    {
        bool isUiSmoke = string.Equals(Environment.GetEnvironmentVariable("XMUSIC_UI_SMOKE"), "1", StringComparison.Ordinal);
        if (isUiSmoke || _userApiPool is null) return;
        if (!_userApiPool.GetSources().Any(s => !string.IsNullOrWhiteSpace(s.SourceUrl))) return;

        _ = Task.Run(async () =>
        {
            try
            {
                await Task.Delay(4500, _lifetimeCts.Token).ConfigureAwait(false);
                if (_lifetimeCts.IsCancellationRequested) return;
                DispatcherQueue.TryEnqueue(() =>
                    _ = RunSourceOperationAsync(() => RefreshSubscribedSourcesCoreAsync(userInitiated: false)));
            }
            catch { }
        });
    }

    private async Task RefreshSubscribedSourcesCoreAsync(bool userInitiated)
    {
        if (_userApiPool is null) return;
        var subscribed = _userApiPool.GetSources()
            .Where(s => !string.IsNullOrWhiteSpace(s.SourceUrl))
            .ToList();
        if (subscribed.Count == 0)
        {
            if (userInitiated)
            {
                ShowToast(AppStrings.T("No subscribed URL sources to update", "当前没有可更新的在线订阅音源"));
            }
            return;
        }

        if (userInitiated)
        {
            CustomSourceStatusText.Text = AppStrings.T("Checking subscribed sources for updates…", "正在检查订阅音源更新…");
        }
        Program.LogInfo("UserApi", $"Checking {subscribed.Count} subscribed source(s) for updates (manual={userInitiated})");

        int updated = 0;
        int upToDate = 0;
        int failed = 0;
        string activeId = _userApiPool.ActiveId;

        foreach (var existing in subscribed)
        {
            if (_lifetimeCts.IsCancellationRequested) return;
            try
            {
                var fetched = await _sdk.FetchCustomSourceScriptAsync(existing.SourceUrl, _lifetimeCts.Token);
                if (string.Equals(fetched.Script, existing.Script, StringComparison.Ordinal))
                {
                    upToDate++;
                    continue;
                }

                var merged = fetched with
                {
                    Id = existing.Id,
                    Enabled = existing.Enabled,
                    AllowShowUpdateAlert = existing.AllowShowUpdateAlert,
                };
                bool isActive = string.Equals(existing.Id, activeId, StringComparison.Ordinal);
                await Task.Run(() => _sdk.LoadCustomSourceById(merged.Id, merged.Name, merged.Script, setActive: isActive));
                if (_lifetimeCts.IsCancellationRequested) return;

                _userApiPool.AddOrUpdate(merged, setActive: isActive);
                _failedSources.Remove(merged.Id);
                _userApiPool.Health.Reset(merged.Id);
                if (isActive) _loadedSourceName = merged.Name;
                updated++;
                Program.LogInfo("UserApi", $"Updated source '{merged.Name}' (v{existing.Version} -> v{merged.Version})");
            }
            catch (Exception ex)
            {
                failed++;
                Program.LogWarn("UserApi", $"Failed updating '{existing.Name}' ({existing.SourceUrl}): {ex.Message}");
            }
        }

        string summary = (updated, upToDate, failed) switch
        {
            (> 0, _, 0) => AppStrings.T($"Updated {updated} source(s), {upToDate} up to date", $"已更新 {updated} 个音源，{upToDate} 个已是最新"),
            (> 0, _, > 0) => AppStrings.T($"Updated {updated}, {failed} failed", $"已更新 {updated} 个音源，{failed} 个失败"),
            (0, > 0, 0) => AppStrings.T($"All {upToDate} subscribed source(s) are up to date", $"全部 {upToDate} 个订阅音源均为最新版本"),
            _ => AppStrings.T($"Source update failed ({failed} error(s))", $"音源更新失败（{failed} 个出错）"),
        };

        if (userInitiated || updated > 0)
        {
            CustomSourceStatusText.Text = summary;
            if (userInitiated)
            {
                ShowToast(summary);
            }
        }
        Program.LogInfo("UserApi", $"Source update check finished: updated={updated}, upToDate={upToDate}, failed={failed}");
    }

    private async void OnImportLocalSourceFileClick(object sender, RoutedEventArgs e)
    {
        string? filePath = ShowOpenJsFileDialog(_hwnd);
        if (string.IsNullOrWhiteSpace(filePath) || !File.Exists(filePath)) return;

        await RunSourceOperationAsync(async () =>
        {
            if (_userApiPool is null) throw new InvalidOperationException("Source storage unavailable");
            string script = (await File.ReadAllTextAsync(filePath, Encoding.UTF8)).TrimStart('\uFEFF');
            if (string.IsNullOrWhiteSpace(script)) throw new InvalidDataException("Empty script file");

            string fallbackName = Path.GetFileNameWithoutExtension(filePath);
            string id = "win_file_" + Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(Path.GetFullPath(filePath).ToLowerInvariant())))[..22];
            string loadedName = await Task.Run(() => _sdk.LoadCustomSourceById(id, fallbackName, script, setActive: true));
            if (_lifetimeCts.IsCancellationRequested) return;

            var stored = new StoredUserApiSource(id, loadedName, string.Empty, script);
            _userApiPool.AddOrUpdate(stored, setActive: true);
            _failedSources.Remove(id);
            ShowActiveSource(stored);
            Program.LogInfo("UserApi", $"Imported local source file '{loadedName}' ({Path.GetFileName(filePath)})");
            ShowToast(AppStrings.T($"Imported local source: {loadedName}", $"已导入本地音源：{loadedName}"));
        });
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct OpenFileNameW
    {
        public int lStructSize;
        public nint hwndOwner;
        public nint hInstance;
        public string lpstrFilter;
        public nint lpstrCustomFilter;
        public int nMaxCustFilter;
        public int nFilterIndex;
        public nint lpstrFile;
        public int nMaxFile;
        public nint lpstrFileTitle;
        public int nMaxFileTitle;
        public string? lpstrInitialDir;
        public string? lpstrTitle;
        public int Flags;
        public short nFileOffset;
        public short nFileExtension;
        public string? lpstrDefExt;
        public nint lCustData;
        public nint lpfnHook;
        public string? lpTemplateName;
        public nint pvReserved;
        public int dwReserved;
        public int FlagsEx;
    }

    [DllImport("comdlg32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool GetOpenFileNameW(ref OpenFileNameW lpofn);

    private static string? ShowOpenJsFileDialog(nint ownerHwnd)
    {
        const int maxChars = 1024;
        nint fileBuf = Marshal.AllocHGlobal(maxChars * 2);
        try
        {
            Marshal.WriteInt16(fileBuf, 0);
            var ofn = new OpenFileNameW
            {
                lStructSize = Marshal.SizeOf<OpenFileNameW>(),
                hwndOwner = ownerHwnd,
                lpstrFilter = "JavaScript Source (*.js)\0*.js\0All Files (*.*)\0*.*\0\0",
                lpstrFile = fileBuf,
                nMaxFile = maxChars,
                lpstrTitle = AppStrings.T("Select Custom Music Source Script", "选择自定义音源脚本 (.js)"),
                Flags = 0x00080000 | 0x00001000 | 0x00000800, // OFN_EXPLORER | OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST
            };
            return GetOpenFileNameW(ref ofn) ? Marshal.PtrToStringUni(fileBuf) : null;
        }
        catch (Exception ex)
        {
            Program.LogCrash("ShowOpenJsFileDialog", ex);
            return null;
        }
        finally
        {
            Marshal.FreeHGlobal(fileBuf);
        }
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

    // MARK: - Private Radio (Channel-Card Station Mode)

    private (string BadgeEn, string BadgeZh, string TitleEn, string TitleZh, string DescEn, string DescZh) GetRadioChannelMeta(string genreId) =>
        genreId switch
        {
            "mandopop" => ("CHANNEL · MANDOPOP", "频道 · 华语流行", "Mandopop", "华语流行", "Timeless Chinese ballads, urban pop hits, and expressive vocals.", "精选经典华语金曲、流行热单与细腻抒情人声。"),
            "western" => ("CHANNEL · WESTERN", "频道 · 欧美流行", "Western Pop", "欧美流行", "Chart-topping pop, R&B grooves, and synth-wave classics.", "潮流欧美热单、丝滑 R&B 律动与复古合成器流行。"),
            "rock" => ("CHANNEL · ROCK", "频道 · 摇滚独立", "Rock & Indie", "摇滚与独立", "Electric guitars, driving drums, and live-house energy.", "炽热电吉他、澎湃鼓点与 Livehouse 现场律动。"),
            "folk" => ("CHANNEL · FOLK", "频道 · 民谣原声", "Acoustic Folk", "民谣与原声", "Warm acoustic strings and intimate storytelling lyrics.", "温暖木吉他弹唱与娓娓道来的城市故事。"),
            "acg" => ("CHANNEL · ACG", "频道 · ACG 动漫", "ACG & Anime", "ACG 动漫", "Anime themes, J-Pop melodies, and iconic game soundtracks.", "燃系动画主题曲、日系流行旋律与经典游戏原声。"),
            "light" => ("CHANNEL · CHILL", "频道 · 轻音乐专注", "Chill & Focus", "轻音乐与专注", "Ambient piano, lo-fi beats, and serene instrumental scores.", "舒缓钢琴、Lo-Fi 节奏与沉浸式纯音乐氛围。"),
            _ => ("ON AIR · PERSONALIZED", "专属 · 私人漫游", "Personalized Roam", "私人漫游", "Blends your favorites, listening footprint, and fresh discoveries into a seamless flow.", "融合你的红心收藏、听歌足迹与本地口味画像，为你持续发现合拍好歌。"),
        };

    private void OnNavPrivateRadioClick(object sender, RoutedEventArgs e)
    {
        Visuals.Motion.AnimateJellyPill(NavPrivateRadioBtn);
        ShowPage(PrivateRadioPage);
        RefreshRadioChannelUi();
    }

    private async void OnRadioRefreshClick(object sender, RoutedEventArgs e) =>
        await StartRadioChannelAsync(_activeRadioGenre, autoPlay: true);

    private async void OnRadioChannelClick(object sender, RoutedEventArgs e)
    {
        if (sender is Button btn)
        {
            string genreId = btn.Tag as string ?? string.Empty;
            _activeRadioGenre = genreId;
            if (!string.IsNullOrEmpty(genreId))
            {
                _tasteProfile?.SetSeedGenres([genreId]);
            }
            RefreshRadioChannelUi();
            await StartRadioChannelAsync(genreId, autoPlay: true);
        }
    }

    private void RefreshRadioChannelUi()
    {
        var meta = GetRadioChannelMeta(_activeRadioGenre);
        RadioHeroBadgeText.Text = AppStrings.T(meta.BadgeEn, meta.BadgeZh);
        RadioActiveChannelTitle.Text = AppStrings.T(meta.TitleEn, meta.TitleZh);
        RadioActiveChannelDesc.Text = AppStrings.T(meta.DescEn, meta.DescZh);

        if (_currentTrack is not null)
        {
            RadioNowTrackText.Text = AppStrings.T(
                $"Now Playing: {_currentTrack.Name} — {_currentTrack.Singer}",
                $"正在播放：{_currentTrack.Name} — {_currentTrack.Singer}"
            );
            RadioHeroCoverImage.Source = DockCoverImage.Source;
        }
        else
        {
            RadioNowTrackText.Text = AppStrings.T(
                "Click Start Radio or pick any channel below",
                "点击开始收听，或直接选择下方电台频道"
            );
        }

        var activeBrush = ResolveThemeBrush("NavActivePillBrush");
        var idleBrush = ResolveThemeBrush("GlassCardSurfaceBrush");
        var activeBorder = ResolveThemeBrush("XmusicAccentBrush");
        var idleBorder = ResolveThemeBrush("GlassCardBorderBrush");

        (Button Btn, string Id)[] cards =
        [
            (RadioChannelRoamBtn, ""),
            (RadioGenreMandopopBtn, "mandopop"),
            (RadioGenreWesternBtn, "western"),
            (RadioGenreRockBtn, "rock"),
            (RadioGenreFolkBtn, "folk"),
            (RadioGenreAcgBtn, "acg"),
            (RadioGenreChillBtn, "light"),
        ];
        foreach (var (card, id) in cards)
        {
            if (card is null) continue;
            bool isSelected = string.Equals(_activeRadioGenre, id, StringComparison.OrdinalIgnoreCase);
            if (activeBrush is not null && idleBrush is not null)
            {
                card.Background = isSelected ? activeBrush : idleBrush;
            }
            if (activeBorder is not null && idleBorder is not null)
            {
                card.BorderBrush = isSelected ? activeBorder : idleBorder;
            }
        }
    }

    private async Task StartRadioChannelAsync(string genreId, bool autoPlay)
    {
        if (_radioEngine is null) return;
        RadioSpinner.IsActive = true;
        RadioSpinner.Visibility = Visibility.Visible;
        try
        {
            string? seed = string.IsNullOrWhiteSpace(genreId) ? null : genreId;
            var batch = await _radioEngine.GenerateBatchAsync(_sdk, seed, targetCount: 24);
            if (batch.Count == 0)
            {
                RadioNowTrackText.Text = AppStrings.T("No recommendations available right now", "当前频道暂无可用推荐，请稍后重试");
                return;
            }
            var tracks = batch.Select(c => c.Track).ToList();
            if (autoPlay)
            {
                SetQueueAndPlay(tracks, tracks[0]);
            }
            RefreshRadioChannelUi();
        }
        catch (Exception ex)
        {
            ShowToast(AppStrings.T($"Radio failed: {ex.Message}", $"私人电台加载失败：{ex.Message}"));
        }
        finally
        {
            RadioSpinner.IsActive = false;
            RadioSpinner.Visibility = Visibility.Collapsed;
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
