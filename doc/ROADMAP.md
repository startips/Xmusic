# Xmusic 演进路线图与优化方案（基于 v3.1.0 代码审计）

> 文档生成时间：2026-12-04  
> 适用范围：`dev` 分支（v3.1.0 底座）——涵盖 Android 原生 Kotlin 引擎、JS/TS 核心业务逻辑、自定义源沙箱与 Material 3 Expressive 前端交互层。

---

## 项目现状简评

Xmusic（v3.1.0）在完成全量 Kotlin + Media3 `1.8.0` 重构后，已经具备非常稳固的技术底座：
- **原生播放与音效内核**：自研 Media3 `ExoPlayer` 控制器、Gapless 下一曲预挂载、`SimpleCache` 全曲缓存与前置预加载，内置零 GC 64 位浮点 DSP（5 段参量均衡器 + 低音增强 + 响度增益 + 启停包络）与免录音权限的实时 PCM FFT 频谱管线。
- **高性能持久化底座**：自研 SQLite WAL 关系型歌单引擎（`playlist_tracks` 增量读写 + 超长 KV 溢出文件存储 + 旧版 AsyncStorage 无损迁移）。
- **沙箱与前端体验**：QuickJS 自定义源直连 OkHttp、M3 Expressive 动态主题/封面流转色、120Hz 原生流体背景、逐字卡拉 OK 歌词、歌词金句海报、本机听歌足迹与 4×1 / 4×2 桌面微件。

基于全仓深度审阅，后续改造按**「第一批：高优 Bug 与稳定性修复 → 第二批：高价值新功能规划 → 第三批：性能、架构与工程化跃升」**三阶段推进。

---

## 第一批：高优 Bug、安全性与稳定性修复

聚焦已实锤的高危崩溃、静默失败、音效/歌词错位与沙箱安全漏洞，改动风险可控且收益最直接。

### Android 原生层
- [x] **修复 `ACTION_MEDIA_BUTTON` 冷启动 FGS 崩溃（Android 12+）**：`MediaButtonReceiver` 通过 `startForegroundService()` 拉起服务时未附带 `started_as_fgs` 标记，`XmusicPlaybackService.onStartCommand` 在该分支补全同步 `startForeground()` 占位通知，并在 `stopIfColdStart()` 清理前移除前台通知。
- [x] **协调硬件 Audio Offload 与自研 DSP 音效**：`XmusicDspConfig` 增加启用状态变更回调，`XmusicPlayerController.applyAudioOffloadPreference` 在 DSP 启用或频谱消费端活跃时关闭硬件 Offload，防止锁屏/切出播放页后均衡器与响度增益静默失效。
- [x] **修复 Gapless 自动切歌恢复错乱与缓存大小硬编码**：`XmusicPlayerController` 保留预挂载下一曲的 `userAgent`/`headers`/`cacheKey` 并在 `onMediaItemTransition` 同步写入 `PlaybackRecoveryStore`；持久化用户配置的 `maxCacheSizeKb`，避免桌面微件冷恢复时硬编码 `512 MiB` 驱逐已有缓存。
- [x] **消除关闭 EQ 瞬间爆音并优化音频线程时钟开销**：`XmusicDspAudioProcessor` 在关闭 DSP 时保留当前滤波器系数至 `wetMix` 35ms 淡出完成再归零，避免增益阶跃爆音；`AudioSpectrumEngine.pushMonoSample` 仅在满一个 FFT Hop（1024 采样）时读取 `System.nanoTime()`，减少 99.9% 的音频线程时钟调用，并原子化 `resetEpoch` 竞态。
- [x] **修复 `SpectrumView` 切换模式后暂停态无限重绘**：`maxDisplayEnergy()` 仅检查当前激活模式的能量数组，并在切换模式时清零非当前模式残余平滑状态，杜绝暂停播放后持续 60/120Hz 空转耗电。
- [x] **修复 SQLite `PRAGMA synchronous = NORMAL` 未生效与数据竞态**：在 `XmusicStorageEngine.onConfigure` 调用 `.moveToFirst()` 真正步进执行 PRAGMA（并补充 `busy_timeout = 5000`）；新增严格 JSON 解析用于 `overwritePlaylistTracks`，避免畸形输入静默清空整张歌单；修复大值 blob 读/删并发竞态，并在事务回滚时清理未提交的 `.dat` 孤儿文件。
- [x] **加固 QuickJS 沙箱安全、修复二进制 Base64 损坏与定时器隔离**：修复 `user-api-preload.js` 中 `updateUrl` 校验将 `||` 误写为 `&&` 的绕过漏洞；封堵 `AsyncFunction` / `GeneratorFunction` / `AsyncGeneratorFunction` 构造器；新增原生 `hex2b64` 通道实现无损二进制 Base64 编码，修复空 hex 输入崩溃；为 `set_timeout` 绑定 `activeKey` 校验与任务追踪，避免切源后旧脚本定时器串台。
- [x] **修复 `LyricPlayer` LRC `.0x` 百分秒解析偏差与线程安全**：移除误剥小数前导零的正则，统一按毫秒整数键对齐原文与译文/罗马音（修正 `[00:01.05]` 被解析成 `1500ms` 的 450ms 偏差），使用 `Long` 毫秒时钟避免 24.85 天溢出，并将 `LyricModule` 所有状态操作收敛至主线程执行。

### JS/TS 核心业务、MusicSDK 与前端 UI
- [x] **修复自动跨源换源首次播放静默卡死与加载超时刷新失效**：`player.ts` 在发起拉链时固定 `requestGettingUrlId`，避免 `online.ts` 原地写入 `toggleMusicInfo` 后 `diffCurrentMusicInfo` 误判切歌而丢弃刚拿到的播放 URL；同时修复播放中超时刷新 URL 被 `playerState.isPlay` 拦截的问题，并在 `stop()` 清理遗留重试/超时定时器。
- [x] **修复「播完当前歌曲退出」被任意播放状态变化误杀**：移除 `service.ts` `PlaybackState` 监听中位于 `switch` 之外的 `isPlayedStop` 退出逻辑，仅在曲终（`PlaybackTrackEnded` / `PlaybackTrackAutoAdvanced`）触发，并在开启「播完退出」时同步撤销预挂载的 Gapless 下一曲。
- [x] **修复倍速播放下逐字卡拉 OK 不同步**：`KaraokeLineText` 改为读取 `settingState.setting['player.playbackRate']` 并监听 `configUpdated` 动态重锚定时间轴。
- [x] **解耦桌面微件实时歌词与蓝牙歌词开关**：初始化时保持原生歌词行分发供桌面卡片/胶囊微件消费，仅在开启 `player.isShowBluetoothLyric` 时覆写系统 MediaSession 标题；移除 `desktopLyric.ts` 中对已转换文本的重复简繁转换。
- [x] **修复 `request.js` 取消/超时混淆与 `musicSdk` 确认缺陷**：区分主动取消（`cancelRequest`）与超时（`timeout`），清理泄漏的定时器；修复酷狗搜索 `childItem` 去重键写错导致 100% 丢弃 `Grp` 结果、QQ 歌词 `promises.set` 缺 key 与 `getIntv` 分钟乘 `3600000` 及重试入参错误、网易云歌词 `getIntv` 倍数错误与评论 `Referer` 请求头拼写错误。
- [x] **修复队列误删、多语言与 UI 状态同步 Bug**：`QueuePopup` 点击行尾删除增加确认弹窗；修复 `en-us.json` `{Total}` 占位符大小写与 `i18n.ts` `$` 字符替换污染及卸载越界；修复评论页同曲刷新无效、`ActiveList` 重命名歌单不刷新顶栏、`Mylist` 搜索栏与多选栏互斥重叠、以及 `ListSearchBar`/`LoadingMask`/`PlayLine` 动画结束回调未解构 `{ finished }` 的问题。

---

## 第二批：高价值新功能规划

围绕「高品质音频体验 + 离线与音源可靠性 + 个性化表达」，补齐核心用户场景：

### 1. 音频引擎与听感进阶
- **真双轨重叠交叉淡入淡出（True Crossfade）**：在原生层引入双解码器/音频混音路径，消除当前单播放器曲尾压低音量导致的响度凹陷，实现真正的重叠平滑混音过渡。
- **10 段 EQ + 多自定义预设 + 分输出设备自动配置**：将 64 位 biquad 管线扩展至 10 段（31Hz–16kHz），支持保存/重命名/删除多套自定义预设，并通过 `AudioDeviceCallback` 区分外放、有线耳机、蓝牙耳机自动切换对应预设。
- **ReplayGain 响度均衡 & 真包络限幅器**：解析音轨内嵌 `REPLAYGAIN_TRACK_GAIN` / `ALBUM_GAIN` 标签自动平衡不同年代/音源曲目的响度；使用带 Attack/Release 的真包络限幅器替代无记忆 `tanh` 削波以消除高增益奇次谐波失真；补充 L/R 声道平衡、单声道混音（单耳佩戴场景）与独立变调（Pitch）控制。
- **Android 14+ USB DAC Bit-Perfect 输出 & 输出路由快捷切换**：集成 `AudioManager.getSupportedMixerAttributes()` 支持外接解码耳放绕过安卓 SRC 重采样，并在播放页提供系统级输出设备切换入口（`MediaRouter2` / Output Switcher）。

### 2. 播放、歌词与睡眠定时体验
- **逐曲歌词时间偏移微调（±0.5s 持久化）+ 快捷翻译/罗马音切换 + 手动搜词**：打通已预留的 `@lyric__*_edited` 存储与 `lyricOffsetUpdate` 事件，在播放页设置弹窗直接提供步进微调与翻译/罗马音开关。
- **睡眠定时增强**：新增 15 / 30 / 45 / 60 分钟及「播完当前曲」一键胶囊；支持「定时仅暂停 + 末尾 15s 柔和淡出」模式，并将定时核心逻辑下沉至原生 `XmusicPlaybackService`，避免 Doze 省电模式下 JS 定时器漂移。
- **播放队列（QueuePopup）增强**：解耦「移出当前播放队列」与「从歌单永久删除」，新增拖拽排序、清空队列、队列内搜索、以及一键将当前队列另存为新歌单。
- **播放页手势与歌词海报扩展**：竖屏封面支持左右滑切歌、下滑最小化；无时间轴纯文本歌词支持长按复制/分享；`LyricShareModal` 增加纯文本复制、多种海报样式（浅色/深色/封面磨砂）及底标开关。

### 3. 音源可靠性、离线缓存与本地音乐库
- **多自定义源故障转移（Failover）+ 在线源订阅更新**：保留在线导入源的订阅 URL 支持一键检查更新；支持多源优先级排序、按平台（`wy`/`tx`/`kg`/`kw`/`mg`）路由、主源失败自动切换备用源，并提供源健康度/响应耗时诊断；打通在线 SDK 对自定义源 `lyric`/`pic` 能力的支持。
- **离线歌单固定缓存 / 下载队列管理**：基于现有 `NativeDownloadHelper` 与 `LIST_IDS.DOWNLOAD` 构建轻量化下载与离线缓存管理页（并发队列、进度反馈、离线自动优先命中、内嵌封面与歌词）。
- **本地音乐库升级**：支持递归扫描子目录与全格式扩展名兜底（`.flac`/`.m4a`/`.opus`/`.ape`/`.ogg`），元数据缺失时回退文件名而非丢弃曲目，新增按「歌手 / 专辑 / 文件夹」浏览与一键清理失效文件。

### 4. 听歌足迹与全量备份
- **听歌足迹可视化与最近播放**：新增 7/30 天听歌时长趋势柱状图、听歌时段分布、连续听歌天数、独立「最近播放」时间轴、以及可分享的足迹总结海报。
- **全量备份与 WebDAV 云同步**：支持一键导入/导出完整状态（歌单 + 设置 + EQ 预设 + 不喜欢规则 + 听歌足迹），并引入 WebDAV 手动/定时备份。

---

## 第三批：性能、架构与工程化跃升

### 1. Android 平台与原生架构升级
- **迁移至 Media3 `MediaLibraryService`**：用 `androidx.media3:media3-session` 替换遗留 `MediaSessionCompat`，系统性根治 FGS 生命周期限制与通知栏 768×768 Bitmap 重复 Binder IPC，并原生解锁 **Android Auto 车载浏览、Wear OS 控播、Android 11+ 系统媒体中心持久化恢复（Media Resumption）**。
- **系统生态细粒度打磨**：新增快捷设置磁贴（Quick Settings Tile）、桌面长按快捷方式（App Shortcuts）、桌面微件 Material You 莫奈动态取色与浅色适配、Android 13+ `AppCompatDelegate.setApplicationLocales()` 应用内语言与系统组件联动、以及 Android 14+ 预测性返回手势支持。
- **AGSL `RuntimeShader` 与 GPU 渲染减负**：在 API 33+ 将 `FluidBgView` 的 6 次全屏绘制与切歌阶段每帧 4 个 `RadialGradient` 分配合并为单 Pass `RuntimeShader`；消除 `WavyProgressView` 丝带模式每帧 `BlurMaskFilter` 高斯模糊缓存 miss；统一三处重复生成的 64×64 噪点纹理单例；优化 `XmusicSplashOverlay` 退场透明通道为硬件视图 `alpha`。

### 2. 网络、图片栈与 SQLite 深层优化
- **统一 5 套 HTTP 客户端**：收敛 `DefaultHttpDataSource`、`QuickJsHttpClient`（单例池化并正确关闭）、`NativeDownloadHelper`、Glide、RN OkHttp 为共享 `OkHttpClient` + `media3-datasource-okhttp`，并配置分段 `LoadErrorHandlingPolicy`（5xx 退避重试、403/410 过期链接快速失效重拉）。
- **去除 Glide 重复图片栈**：通知栏与封面取色直接复用 React Native 已内置的 Fresco `ImagePipeline`，消除双份内存/磁盘缓存与冗余包体。
- **SQLite FTS5 万曲检索 & 恢复状态精准化**：为 `playlist_tracks` 增加 `name`/`singer`/`album`/`source` 索引列及 `FTS5` 虚表支持原生分页搜索排序；`multiGet` 改用批量 `IN (...)` 查询；`SavedPlayInfo` 持久化 `musicId` 防止歌单变动后恢复错歌；将缓存查询与清理迁移至 `Dispatchers.IO`。

### 3. 前端渲染、适配、包体瘦身与质量门禁
- **降低动态封面色重渲染风暴与列表虚拟化调优**：拆分稳定主题色与动态封面色订阅范围、消除 `createActiveTheme` 重复计算；为 `LyricShareModal`/`ListeningStatsModal`/`TimeoutExitEditModal` 在隐藏态卸载内部高频订阅；补齐 `LyricList`/`QueuePopup`/`SongList` 的 `FlatList` 虚拟化参数并用 `Set` 替换多选 `Array.includes`。
- **折叠屏/平板断点 & 双语/无障碍完备化**：`isHorizontalMode` 叠加最小宽度阈值（`>= 600dp`），为「我的列表」「歌单广场」补齐平板常驻双栏；彻底清理 `About`/`PactModal`/桌面微件中的硬编码中文与 `Locale.US` 缺失问题；系统性补全无障碍标签与键盘/焦点导航。
- **R8 深度优化与 CI 质量门禁**：Release 构建开启 `shrinkResources true`、切换 `proguard-android-optimize.txt`、收窄 `player.**`/`view.**` 的 `-keep` 范围释放 DSP/Canvas 内联优化，校验 `.so` 16KB 页对齐；清理 `setting.ts` 僵尸强覆盖设置与废弃历史文件；将 `tsc --noEmit`、`./gradlew testDebugUnitTest` 及 JS 核心单测纳入 `.github/workflows/build-test.yml`。
