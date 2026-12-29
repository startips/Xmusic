# Xmusic Compose v4 多机型 (DP) 全页面 UI 测试用例

## 1. 测试环境
- **设备环境**：远程 Redroid Android 15 (API 35, `arm64-v8a`)
- **被测包名**：`com.startips.xmusic` (`com.startips.xmusic.MainActivity`)
- **在线测试源**：通过环境变量 `XMUSIC_TEST_SOURCE_URL` 或参数 `--source-url <URL>` 提供
- **架构覆盖**：纯 Kotlin + Jetpack Compose M3E (`compose-v4`)，使用 Compose `semantics { testTagsAsResourceId = true }` 暴露 `resource-id`（`testTag`）供 UIAutomator 精准定位。
- **界面语言覆盖**：覆盖 **英文（`en_us`）** 与 **简体中文（`zh_cn`）** 双语界面，在 `SettingsSheet` 内实时切换 `English` / `简体中文` 验证排版换行、窄屏截断、弹窗与歌单标签本地化。
- **性能指标**：每个 DP 机型结束后采集 `adb shell dumpsys gfxinfo com.startips.xmusic` 统计 `Total frames`、`Janky frames (%)` 与 P50/P90/P95/P99 帧耗时。

## 2. 覆盖的 DP 机型矩阵
| Profile ID | 物理分辨率 (px) | 密度 (dpi) | 逻辑尺寸 (dp) | 方向 | 代表机型 |
|---|---|---|---|---|---|
| `compact_360dp` | `1080x2400` | `480` | `360 x 800 dp` | 竖屏 | 小米/Redmi/三星等标准窄屏小机身 (`360dp`) |
| `standard_393dp` | `1080x2340` | `440` | `393 x 851 dp` | 竖屏 | Pixel 8 / Galaxy S 系列主流 19.5:9 屏 (`393dp`) |
| `flagship_411dp` | `1080x2400` | `420` | `411 x 914 dp` | 竖屏 | Pixel 10 / Pixel Pro / 一加 / 主流 20:9 旗舰屏 (`411dp`) |
| `xiaomi14u_2k` | `1440x3200` | `560` | `411 x 914 dp` | 竖屏 | 小米 14 Ultra 2K WQHD+ (`3.5x` 高密屏) |
| `ultra_430dp` | `1290x2796` | `480` | `430 x 932 dp` | 竖屏 | 大尺寸 Pro Max / Ultra 旗舰屏 (`430dp`) |
| `landscape_851dp` | `2340x1080` | `440` | `851 x 393 dp` | 横屏 | 手机横屏 / 折叠屏展开态 (`NavigationRail` + 播放页分栏) |
| `car_zeekr7x_1024dp` | `2560x1536` | `400` | `1024 x 614 dp` | 宽横屏 (5:3) | 极氪 7X 16 英寸 3.5K 中控屏（等效 `3200x1920 @ 480dpi`，车机模式默认 `125%` 缩放） |
| `car_container_960dp` | `1920x1152` | `320` | `960 x 576 dp` | 宽横屏 (5:3) | 车机应用容器/极拓紧凑视口叠加 `140%` 高缩放边界（等效 `685 x 411 dp`） |

## 3. 用例清单 (`V4-01` ~ `V4-14`)

| 用例编号 | 检查页面 / 模块 | 操作步骤 | 预期结果与检查点 |
|---|---|---|---|
| `V4-01` | 启动与首页 (`XmusicApp`) | 重置显示参数与 `gfxinfo`，清 logcat 后 `am start -W` 拉起应用 | 无启动崩溃，`nav_search` 等主导航与 `FloatingPlayerBar` 正常渲染 |
| `V4-02` | 导入并激活自定义源 (`UserApi`) | 点右上 `btn_settings` 打开设置弹窗，若未就绪则点击 `btn_test_source`（或填入 URL 点 `btn_import_source`）并轮询等待 | `settings_api_status` 变为 `初始化成功` / `Successfully initialized` |
| `V4-03` | 中英双语切换 (`Language`) | 在 `compact_360dp`、`flagship_411dp`、`landscape_851dp` 下分别切 `English` (`lang_en_us`) 与 `简体中文` (`lang_zh_cn`) | 主导航文案实时切换（`Search`/`Playlists`/`Charts`/`Your Library` ↔ `搜索`/`歌单`/`排行榜`/`我的列表`），无截断重叠 |
| `V4-04` | 首页 - 搜索与热搜 (`SearchScreen`) | 切至 `nav_search`（必要时清空输入） | `source_chip_all` / `source_chip_wy` 音源切换条、`search_input` 与热门搜索词标签（`search_hot_word_0`）完整渲染 |
| `V4-05` | 首页 - 聚合搜索与点播 (`SearchScreen`) | 在 `source_chip_all` 下于 `search_input` 输入 `Mojito` 提交，等待 `track_item_0`，收藏首曲（首次）并点击播放 | 展示多源聚合搜索结果与音源角标，`player_bar` 更新为当前曲目并触发加载/自动换源 |
| `V4-05B` | 弹窗 - 单曲菜单与评论 (`TrackActionSheet` / `CommentsSheet`) | 在 `compact_360dp` 与 `flagship_411dp` 点击 `track_more_0` 打开单曲菜单，校验菜单项后点击 `action_comments` | 弹出 `track_action_sheet`（下一首、收藏、评论、换源、分享），进入 `comments_sheet` 并渲染热门/最新评论区 |
| `V4-06` | 首页 - 歌单广场 (`SongListScreen`) | 切至 `nav_songlist` | 分类标签与自适应封面网格（`songlist_card_0`）正常渲染 |
| `V4-07` | 弹窗 - 歌单详情 (`ModalBottomSheet`) | 点击 `songlist_card_0` 打开 `songlist_detail_sheet` | 歌单封面、标题、`songlist_detail_collect`、`songlist_detail_play_all` 及歌曲列表正常显示（横竖屏无按钮挤压/标题重叠） |
| `V4-08` | 首页 - 排行榜 (`LeaderboardScreen`) | 切至 `nav_top` | 音源切换条、榜单切换条、`leaderboard_play_all` 与榜单曲目（`track_item_0`）正常展示 |
| `V4-08B` | 排行榜 - 多音源切换 (`LeaderboardScreen`) | 在 `flagship_411dp` 与 `compact_360dp` 下依次点击 `source_chip_kw` 与 `source_chip_tx` | 非 WY 音源（酷我、QQ 音乐，由 Rust `xmusic-sdk` 驱动）实时拉取榜单与曲目并渲染 `track_item_0` |
| `V4-09` | 首页 - 我的列表 (`MyLibraryScreen`) | 切至 `nav_love`，校验 L1 曲库总览（快捷栏 + 2×2 内置磁贴 + 纵向歌单列表）并进入 `library_tab_love` L2 详情（横屏校验双栏） | `library_builtin_grid`、`library_create_playlist_btn`、`library_import_btn`、`library_stats_btn` 与 L2 `library_header` / 已收藏曲目正常展示 |
| `V4-09B` | 曲库 - 歌单管理、多选批量与排序 (`MyLibraryScreen`) | 在 `compact_360dp` / `flagship_411dp` 新建自定义歌单 `M3Test`，从收藏多选全选并批量加入该歌单，切换至 `M3Test` 执行排序并清理删除测试歌单 | 自建歌单增删改、多选批量操作（`add_to_playlist_sheet`）与歌曲排序（`library_sort_sheet`）正常 |
| `V4-09C` | 曲库 - 下载、本地扫描与标签编辑 (`TrackDownloadManager` / `LocalMusicRepository` / `LocalTagEditorSheet`) | 对首曲触发 `action_download_track`，切至 `library_tab_download` 等待完成并落盘 `Download/Xmusic`，再往 `/sdcard/Music/` 放置本地样本切至 `library_tab_local` 点击 `library_scan_local_btn`（验证跳过 `Download/Xmusic` 且扫出本地样本），打开 `action_edit_tags` 保存 | 歌曲可真实下载落盘至 `Download/Xmusic`，「本地音乐」扫描自动跳过 `Download/Xmusic` 并扫出 `/sdcard/Music/` 样本，标签编辑器（`tag_editor_sheet`）保存成功 |
| `V4-09D` | 曲库 - 本机听歌统计报表 (`ListeningStatsSheet`) | 在 `compact_360dp` / `flagship_411dp` 点击 `library_stats_btn` 打开统计报表，切换 `stats_tab_recent` 与 `stats_tab_overview` | 弹出 `listening_stats_sheet`，KPI 时长/趋势图/最近播放与报告海报分享入口完整渲染 |
| `V4-09D2` | 曲库 - 音乐足迹海报预览 (`StatsPosterPreviewSheet`) | 在 `ListeningStatsSheet` 点击 `stats_share_poster_btn` | 弹出 `stats_poster_preview_sheet` 展示海报预览（`stats_poster_preview`）与独立的保存相册（`stats_poster_save_btn`）/分享（`stats_poster_confirm_share_btn`）按钮，且打开预览不会静默写入 `Pictures/Xmusic` |
| `V4-10` | 播放详情页 - 实时在线播放 (`PlayDetailOverlay`) | 点击 `player_bar` 进入 `play_detail_root`，间隔 4.0s 采样 `play_detail_position` | 播放秒数真实推进（`t2 > t1`），显示解码/音质徽章（`play_detail_format_badge`）且无报错条 |
| `V4-11` | 播放详情页 - 歌词视图 (`SyncedLyricList`) | 竖屏点击 `play_detail_lyrics_toggle`（横屏直接验证右侧分栏 `play_detail_lyrics_list`） | 歌词列表正常渲染，竖屏可切回封面视图 |
| `V4-11B` | 播放页 - 5段参数 DSP 均衡器 (`EqualizerSheet`) | 在 `compact_360dp` / `flagship_411dp` 点击 `play_detail_eq_btn` 打开 `equalizer_sheet`，切换 `eq_preset_rock`，保存自定义方案 `M5EQ` 后删除 | 5 段频率滑杆、重低音/响度增强、音量均衡开关及自定义方案保存/删除均正常响应 |
| `V4-11C` | 播放页 - 金句歌词海报 (`LyricPosterSheet`) | 点击 `play_detail_poster_btn` 打开 `lyric_poster_sheet` | 实时海报卡片预览（`lyric_poster_preview`）与分享/保存相册按钮正常渲染 |
| `V4-12` | 弹窗 - 播放队列 (`QueueSheet`) | 点击 `play_detail_queue_btn` 打开 `play_detail_queue_sheet` | 队列弹窗正常弹出与关闭 |
| `V4-12B` | 弹窗 - 定时关闭 (`SleepTimerSheet`) | 在 `compact_360dp` 与 `flagship_411dp` 关闭队列后点击 `play_detail_sleep_btn`，点击 `sleep_preset_15` 后再取消 | 弹出 `sleep_timer_sheet`，倒计时激活并可正常取消 (`sleep_timer_cancel`)，随后返回首页 |
| `V4-12C` | 桌面微件同步与控播指令 (`XmusicWidgetUpdater` / `XmusicPlaybackService`) | 在 `compact_360dp` / `flagship_411dp` 播放期间校验 `xmusic_widget_state.xml` 状态同步并下发 `xmusic_toggle_favorite` / `xmusic_widget_play_pause` 指令 | `xmusic_widget_state.xml` 实时同步当前曲目与播放态，微件服务指令响应无异常 |
| `V4-13` | 设置与深色主题切换 (`SettingsSheet`) | 暂停播放，打开设置切换音质为 `FLAC` (`quality_flac`)、切换暗色模式（`theme_dark`）、验证自定义种子色（`#6366F1` 应用与重置）后再恢复跟随系统（`theme_system`） | 设置弹窗与首页深色模式 M3E 配色与系统栏图标反色渲染正常，无纯黑底/对比度异常 |
| `V4-13C` | 设置 - 缓存管理与桌面微件固定 (`SettingsSheetContent`) | 在 `compact_360dp` / `flagship_411dp` 滚动设置底部检查 `settings_storage_cache_section` 与 `settings_widgets_section` | 缓存统计、缓存上限选择与 4×1 / 4×2 桌面微件添加按钮渲染完整 |
| `V4-13D` | 设置 - 本地与 WebDAV 备份及 LX 同步 (`BackupSyncSheet`) | 切换 `crossfade_4` 后打开 `settings_open_backup_sync_btn`，点击 `backup_local_export_btn` 并核验 WebDAV/Sync 输入框 | 导出完整 JSON 备份至本地并返回成功提示（`backup_sync_feedback`），WebDAV 与 LX Sync 配置区完整渲染 |
| `V4-13E` | 设置 - 权限引导与“关于与更新”合并页 (`AboutSheet`) | 重开设置滚动至 `settings_open_update_btn` 打开 `update_sheet` | 展示稳定版/测试版通道切换（`update_channel_stable` / `update_channel_dev`）及版本检查区 |
| `V4-14` | 冷重启持久化 (`flagship_411dp`) | `am force-stop` 后重新 `am start -W` | 无崩溃、保持 `zh_cn` 语言、`api_status_pill` 10s 内恢复就绪、`nav_love` 保留收藏、设置保留 `quality_flac` |

## 4. 车机模式专项测试用例 (`V4-CAR-01` ~ `V4-CAR-08`)

适用 Profile：`car_zeekr7x_1024dp`（主测，默认 `125%` 缩放）与 `car_container_960dp`（`140%` 高缩放紧凑视口回归），覆盖中/英双语与实时在线播放。

| 用例编号 | 检查页面 / 模块 | 操作步骤 | 预期结果与检查点 |
|---|---|---|---|
| `V4-CAR-01` | 设置 - 车机适配卡片与实时窗口诊断 (`SettingsSheet`) | 在 `car_zeekr7x_1024dp` 打开设置弹窗，滚动至 `settings_car_section` 并开启 `settings_car_mode_switch` | 平滑展开车机配置项：界面缩放（`settings_car_scale_value`、`settings_car_scale_minus`/`plus` 及 `car_scale_100`~`car_scale_155`）、保持屏幕常亮（`settings_car_keep_screen_on_switch`）、忽略音频打断（`settings_car_ignore_audio_focus_switch`）及窗口诊断条（`settings_car_display_diag` 准确显示当前 `px / dp / dpi / 缩放%`）；关闭开关后恢复普通横屏布局 |
| `V4-CAR-02` | 主框架 - 左舵主驾导航柱与状态徽章 (`XmusicApp` / `FloatingNavRail` / `HomeTopBar`) | 关闭设置返回首页，观察左侧导航柱与顶栏，并点击 `car_rail_settings` 与 `car_mode_badge` | 左侧导航柱加宽至 `96dp`、4 个主 Tab 图标与字号放大；底部主驾触手可及区域渲染当前封面快捷入口（`car_rail_now_playing`）与设置入口（`car_rail_settings`）；顶栏显示 `car_mode_badge`（如 `车机模式 · 125%` / `Car Mode · 125%`），点击均可直达设置页 |
| `V4-CAR-03` | 主框架 - 左舵主驾播控条与系统栏避让 (`FloatingPlayerBar`) | 切至 `nav_top` 点播 `track_item_0` 开始在线播放，检查底部播控条布局与系统 Dock 相对位置 | `player_bar_prev`、`player_bar_toggle`、`player_bar_next`、`player_bar_fav` 置于左侧紧邻主驾一侧且按钮热区放大；右侧完整展示封面、歌名、实时歌词、时长与波浪进度条；底部正确避让系统 Dock / Taskbar，无遮挡裁切 |
| `V4-CAR-04` | 首页 - 车机大热区浏览页 (`SongListScreen` / `LeaderboardScreen` / `MyLibraryScreen` / `TrackListItem`) | 依次切换 `nav_songlist`、`nav_top`、`nav_love` 并滚动浏览 | 歌单广场自适应展示 4 列及以上大封面网格；我的列表保持双栏 Master-Detail 布局；`TrackListItem` 行高（`68dp`）与收藏/更多按钮热区显著放大，无文字截断或元素重叠 |
| `V4-CAR-05` | 播放详情页 - 左舵沉浸双栏与大字歌词 (`PlayDetailOverlay` / `SyncedLyricList`) | 点击 `car_rail_now_playing` 或 `player_bar` 进入 `play_detail_root`，间隔采样播放进度并点击歌词行跳转 | 左半屏（45%）完整呈现 `play_detail_close` 大圆返回键、封面与曲目信息、大尺寸操作行（音质/收藏/模式/评论/队列）、粗高易拖进度条与超大三键播控（`play_detail_prev` / `play_detail_toggle` / `play_detail_next`）；右半屏（55%）全高展示大字号高对比双语同步歌词（`play_detail_lyrics_list`）及右上 `play_detail_settings_btn`，进度正常推进 |
| `V4-CAR-06` | 硬件按键与音频焦点策略 (`MainActivity` / `XmusicPlayerController`) | 在沉浸播放页前台依次发送 `input keyevent KEYCODE_MEDIA_NEXT`、`KEYCODE_MEDIA_PREVIOUS`、`KEYCODE_MEDIA_PLAY_PAUSE`；再进入设置切换 `settings_car_ignore_audio_focus_switch` | 方向盘/外设媒体键可直接触发切歌与播放暂停，封面及歌词同步更新；开启「忽略导航/语音音频打断」后播放不断流、无崩溃 |
| `V4-CAR-07` | 边界视口 - 高缩放紧凑布局防溢出 (`car_container_960dp` + `140%`) | 切至 `1920x1152 @ 320dpi`，打开设置点击 `car_scale_140` 切换为 `140%` 缩放，分别检查首页与沉浸播放页 | 保持横屏车机布局不误回退手机竖屏；沉浸播放页左栏自动切换为横向紧凑封面头，所有播控按钮、操作行、进度条及左侧导航柱全部完整显示，零溢出、零裁切 |
| `V4-CAR-08` | 双语一致性与设备本地隔离 (`Language` + `CarModeUnitTest`) | 在车机模式下切换 `lang_en_us`（English）与 `lang_zh_cn`（简体中文）并核验设置/首页/播放页；同步运行单元测试 `./gradlew testDebugUnitTest --tests com.startips.xmusic.CarModeUnitTest` | 中英双语文案（含车机设置卡片、窗口诊断条、`Car Mode · 125%` ↔ `车机模式 · 125%`）无异常换行或截断；单元测试验证 `car.*` 4 项配置持久化、缩放边界裁剪、跨设备同步本地隔离（`LOCAL_ONLY_SETTING_KEYS`）及媒体键映射全部通过 |

### 车机专项测试收尾检查
- 每次执行完车机分辨率测试后，务必重置显示参数并停止应用进程，避免软件渲染空转：
  - `adb shell wm size reset && adb shell wm density reset`
  - `adb shell am force-stop com.startips.xmusic`
  - `adb shell rm -f /sdcard/ui_*.xml`
