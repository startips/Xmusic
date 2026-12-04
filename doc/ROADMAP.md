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

## 第二批：高价值新功能与体验精简（已按实际需求收敛）

围绕「音源导入极简化 + 设置页减负 + 听歌足迹与云备份 + 极简高感知音质升级」分三小批推进，保持界面清爽易用：

### Batch 2.1：设置页精简 & 音源导入极简化
- [x] **设置页 6 Tab → 4 Tab 精简与合理默认化**：合并为「常规 / 播放与音效 / 同步与备份 / 存储与关于」，将 14 项低频开关收敛为合理默认（保留「列表显示专辑名」开关，繁体语言自动开启歌词简转繁，合并双蓝牙歌词开关与资源/元信息缓存，将「数据同步」明确命名为「远端同步」）。
- [x] **音源导入流程极简化（仅保留 1–3 项高价值改动）**：
  1. 「音乐来源」区块直出 `在线导入` / `本地导入` / `管理源` 按钮，移除自定义源弹窗内多余二级下拉菜单；
  2. 打开「在线导入」自动识别剪贴板 `http(s)://` 链接并预填；
  3. 导入成功后自动切换启用，省去二次勾选。

### Batch 2.2：听歌足迹可视化与全量备份 / WebDAV 云同步
- [x] **听歌足迹可视化与最近播放**：新增 7/30 天听歌时长趋势柱状图、24 小时活跃时段分布、连续听歌天数、独立「最近播放」时间轴（点即播），以及可分享的足迹总结海报。
- [x] **全量备份与 WebDAV 云同步**：支持一键导入/导出完整状态（歌单 + 设置 + 不喜欢规则 + 听歌足迹），并引入 WebDAV 手动/自动备份与历史快照恢复（兼容坚果云 / Alist / Nextcloud）。

### Batch 2.3：极简高感知音频引擎升级
- [x] **真包络限幅器（0 新增设置）**：用立体声联动 Peak-Hold / 平滑 Release（100ms，Ceiling 0.96）真包络限幅器替代无记忆 `tanh` 削波，消除高增益下的削波失真。
- [x] **音量均衡（ReplayGain 单开关）**：解析音轨内嵌 ReplayGain / R128 响度标签，无标签流媒体启用慢速自适应 RMS AGC 平滑拉平不同曲目音量差。
- [x] **5 段 EQ + 命名自定义方案下拉选择 + 分设备自动记忆**：保持简洁 5 段频响、支持命名保存/删除自定义 EQ 方案并纳入全量备份与 WebDAV 同步，且支持按外放/有线/蓝牙自动切回上次方案。

---

## 第三批：性能、架构与工程化跃升

### 1. Android 平台与原生架构升级
- [ ] ~~**迁移至 Media3 `MediaLibraryService`**~~：按需略过（Android Auto / Wear OS 国内场景极少使用，保持稳定的 `XmusicPlaybackService` + `MediaSessionCompat`）。
- [x] **系统生态细粒度打磨**：完成桌面微件日/夜模式及 Android 12+ Material You 莫奈动态取色与自适应对比度、中英繁三端原生字符串资源与 `Locale.US`/`Locale.ROOT` 格式化修复，并开启 Android 14+ `enableOnBackInvokedCallback` 预测性返回手势支持（按需略过下拉快捷设置磁贴）。
- [x] **AGSL `RuntimeShader` 与视觉渲染跃升**：API 33+ 将 `FluidBgView` 升级为单 Pass AGSL `RuntimeShader`（解锁高刷平滑域变形 + 无色带微粒 + 零渐变对象分配）；消除 `WavyProgressView` 丝带模式每帧 `BlurMaskFilter` 高斯模糊缓存失效；抽离共享 `DitherNoiseShader` 单例替换 3 处重复生成；`XmusicSplashOverlay` 退场改用硬件 `View.alpha` 与安全异步卸载。

### 2. 网络与 SQLite 深层优化
- [x] **统一 HTTP 连接池与智能重试策略**：新增 `XmusicHttpClients`（共享 16 连接池与 Dispatcher），统一 Media3（`media3-datasource-okhttp`）、`QuickJsHttpClient`、`NativeDownloadHelper`、Glide 与 RN `OkHttpClientProvider`（保留 `ReactCookieJarContainer`）；新增 `XmusicLoadErrorHandlingPolicy` 对 HTTP 400/401/403/404/410 过期链接快速失败重拉、对 408/429/5xx 保留指数退避重试。
- [ ] ~~**去除 Glide 重复图片栈**~~：按需略过（保留 Glide 成熟的磁盘/内存缓存与同步 API，风险与收益比更优，改为通过自定义 OkHttp loader 共享连接池）。
- [x] **SQLite 索引检索与恢复状态精准化**：`DB_VERSION` 升至 3，在 `playlist_tracks` 增加 `search_name`/`search_singer`/`search_album` 索引列与增量/升级回填，配合 `searchPlaylistTracks` 实现跨 API 21–36 及中文子串的极速原生检索；`multiGet` 改用分块 `WHERE k IN (...)` 批量查询；`SavedPlayInfo` 持久化 `musicId` 防止歌单变动后恢复错歌，`XmusicPlayerController` 与 `onTaskRemoved` 定期落盘恢复进度；`XmusicPlayerModule` 缓存查询/清理迁移至 `Dispatchers.IO`。

### 3. 前端渲染、适配、包体瘦身与质量门禁
- [x] **降低动态封面色重渲染风暴与列表虚拟化调优**：消除 `createActiveTheme` 双次 `buildM3ThemeColors` 计算并增加有界缓存、`syncNativeSplashTheme` 与封面切歌解耦、`init/theme.ts` 去重 `StatusBar`/`mergeOptions` 调用、`ThemeProvider` 按屏可见性延迟后台重渲染；`LyricShareModal`/`ListeningStatsModal`/`StatsPosterModal`/`TimeoutExitEditModal`/`QualityPopup` 隐藏态彻底卸载高频订阅；补齐 `LyricList`/`QueuePopup` 虚拟化参数并在 `OnlineList`/`Mylist`/`DuplicateMusic` 将多选判断改为 O(1) `Set`。
- [x] **横屏断点、多语言与清理**：`isHorizontalMode` 叠加 `>= 600dp` 最小宽度阈值；完成 `About`、`PactModal` 与桌面微件三端国际化；优化 `setting.ts` 冷启动仅在配置实际变化时落盘，并清理 20 个已废弃历史界面文件。
- [x] **R8 深度优化与 CI 质量门禁**：Release 开启 `shrinkResources true` 与 `proguard-android-optimize.txt`、收窄 `kotlinx.coroutines` 与 `player.**` `-keep` 规则（RN 0.73 原生 `.so` 16KB 页对齐留待后续升级 RN 底座时一并跟进）；将 3 端语言校验、`tsc --noEmit`、`eslint` 与 `./gradlew testDebugUnitTest` 纳入 `.github/workflows/build-test.yml`。
