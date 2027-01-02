# Xmusic for Windows 系统架构与实施方案（ARCHITECTURE.md）

> 本文档定义 **Xmusic for Windows** 的纯原生 WinUI 3 + C#（.NET 9 NativeAOT）工程架构、与 Android / macOS 端及 Go `sync-server` 的跨端数据契约、WASAPI + 64-bit DSP 音频管线、统一 Rust `xmusic-sdk` 接入方案，以及与双端严格路径隔离的 CI/CD 与 Velopack 自动更新闭环。

---

## 1. 架构目标与核心原则

1. **100% Windows 原生壳层 + 统一 Rust 音源底座，零 WebView / Electron / JVM 依赖**：
   - 采用 **C# (.NET 9 NativeAOT) + WinUI 3 (Windows App SDK) + Windows.UI.Composition + Direct3D 11 (HLSL) + Win2D + WASAPI + SQLite WAL**；
   - 底层音源插件（`wasmi`）与自定义源沙箱（`QuickJS-NG`）直接复用 [startips/xmusic-sdk](https://github.com/startips/xmusic-sdk) 发布的 `xmusic_sdk_ffi-windows-x86_64.dll`（UniFFI `0.28.3` + `uniffi-bindgen-cs v0.9.2+v0.28.3`），与 Android（Kotlin UniFFI）、macOS（Swift UniFFI）形成三端完全对称的原生架构。
2. **业务核与 WinUI 壳层解耦**：
   - 所有无 UI 业务逻辑下沉至纯 .NET 类库 **`Xmusic.Core`**（零 WinUI/WinRT 依赖、全 AOT-safe、全 `System.Text.Json` Source Generator），可在 Windows / Linux / macOS 任意环境执行 `dotnet test`；
   - 上层 **`Xmusic.App`** 专注 WinUI 3 界面、Composition 系统合成层动效、D3D11 流体渲染、WASAPI 音频硬件与 Win32 系统集成（桌面分层歌词窗、托盘、SMTC、任务栏缩略图）。
3. **跨端协议 100% 互通且零配置污染**：
   - 歌单、收藏、听歌统计、均衡器方案、不感兴趣规则、设置、自定义音源脚本及备份文件，与 Android、macOS 及 Go `sync-server` 无缝双向同步；
   - 所有 Windows 专属本机配置统一以 `windows.` 为前缀，严格排除在云同步之外，且读写远端设置时原样保留 Android / macOS 未知字段（含 Android Material You `"dynamic"` 主题 ID）。

---

## 2. 总体分层与目录结构

```mermaid
flowchart TD
    subgraph WinApp["Xmusic.App (WinUI 3 + Windows App SDK / .NET 9 NativeAOT)"]
        Windows["窗口与场景 (MainWindow / Settings / MiniPlayer / Tray / Win32 分层桌面歌词)"]
        Views["视图层 (Search / SongList / Leaderboard / PrivateRadio / Library / NowPlaying / Ctrl+K)"]
        Visuals["渲染与动效 (Composition 弹簧系统 / FluidBg HLSL+D3D11 / Win2D 波浪频谱进度条)"]
        SysInt["系统集成 (SMTC / 任务栏缩略图按钮 / 全局热键 / DragDrop / Velopack 自动更新)"]
        AudioBack["音频后端 (WasapiAudioBackend 共享+独占 + MediaFoundation 解码 + 设备热插拔)"]
    end

    subgraph CorePkg["Xmusic.Core (纯 .NET 9 类库, 零 UI 依赖, 100% AOT-safe)"]
        Models["领域模型 (MusicTrack / LyricLine / AppSettings / DspConfig / PlayMode)"]
        SDKs["MusicSdkRegistry + WindowsHostHttpClient (UniFFI C# 绑定 + Fail-Closed SSRF 校验)"]
        UserApi["UserApiRepository (多自定义源 LRU 并发池 / 自动切源 / 音质升级 / 熔断)"]
        Radio["PrivateRadioEngine + TasteProfileStore (本地多通道召回与重排)"]
        Sync["XmusicSyncClient (Gzip REST + WebSocket 30s 心跳 + DPAPI Token + BackupCodec)"]
        Storage["XmusicStorageEngine (SQLite WAL + >256K 字符 Blob 溢出 + playlist_tracks)"]
        DspCore["XmusicDspEngine (64-bit 5 段 EQ / 85Hz Shelf / 限幅) + AudioSpectrumAnalyzer + LyricEngine"]
    end

    subgraph Shared["跨平台共享底座与后端"]
        RustSdk["startips/xmusic-sdk (xmusic_sdk_ffi-windows-x86_64.dll: wasmi + QuickJS-NG)"]
        SyncSrv["sync-server (Go + SQLite + WebSocket 云同步服务端)"]
    end

    Windows --> Views
    Views --> Visuals
    Views --> AudioBack
    SysInt --> AudioBack
    AudioBack -. "无锁频谱环形缓冲" .-> Visuals
    AudioBack --> DspCore
    Views --> SDKs
    Views --> UserApi
    Views --> Radio
    Views --> Storage
    SDKs --> RustSdk
    UserApi --> RustSdk
    Sync --> Storage
    Sync <--> SyncSrv
```

---

## 3. 核心子系统设计

### 3.1 音频管线与 64-bit 零分配 DSP

- **主后端：`WasapiAudioBackend`**：
  - 支持 WASAPI **共享事件驱动模式**（默认低延迟）与 **WASAPI 独占模式**（Bit-perfect Hi-Fi 输出）；
  - 通过 `IMMNotificationClient` 监听设备插拔：拔出当前播放设备自动暂停，主动切换输出设备无缝重建音频图；
   - 每次选曲创建新的 `CancellationToken`，解析、缓存、WASAPI 播放和 UI 事件共用同一标识；仅处理当前曲目的开始与结束事件；
  - 解码优先走 Windows Media Foundation（原生支持 MP3/AAC/FLAC/WAV/ALAC，零 FFmpeg 巨型依赖），配合 `AudioStreamCache`（边听边存动态磁盘 LRU + 活跃文件保护 + HTTP 4xx 快速失败换源）。
- **DSP 参数三端 100% 一致（`XmusicDspEngine`）**：
  - 音频回调内以 `double` 精度零 GC 分配执行，确保同步自 Android / macOS 的 `eq_profiles` 听感完全一致：
    - 5 段参量 EQ 中心频点：**`60 / 230 / 910 / 3600 / 14000 Hz`**，`Q = 0.85`
    - 低频 Shelf 增强：`85 Hz`，`Q = 0.7071`
    - ReplayGain + 慢速 RMS 自适应响度均衡 + 立体声联动限幅器（Ceiling `0.96`）+ NaN 保护
    - 1024-pt Radix-2 FFT 频谱分析，无锁环形缓冲供流体背景与进度条消费（无订阅者时零开销旁路）。

### 3.2 `xmusic-sdk` 接入与安全边界

- 通过 `windows/scripts/fetch_sdk.ps1` 拉取 `startips/xmusic-sdk` 对应版本的 `xmusic_sdk_ffi-windows-x86_64.dll`，使用 `uniffi-bindgen-cs`（与 `uniffi 0.28.3` 对应的 `v0.9.2+v0.28.3`）生成 C# 绑定；
- 自定义脚本下载、脚本发起的请求和音频下载通过 `PublicHttp` 校验目标和每次重定向。直连时检查全部解析地址并连接通过校验的地址；使用系统代理时先在本机校验目标 DNS，最终解析和路由由受信任的系统代理负责。保留 TUN Fake-IP 兼容规则。脚本和 SDK 响应按解压后 **16 MiB** 限制，音频流单独写入磁盘。
- 新脚本先在独立的 SDK 环境中初始化，收到 `Ready` 后再切换。手动更新失败时保留原脚本与已激活的音源。

### 3.3 存储与 6 模块双向云同步

- 数据库位于 `%LOCALAPPDATA%\Xmusic\xmusic_kv.db`（SQLite WAL，`PRAGMA synchronous = NORMAL`，`busy_timeout = 5000`），沿用 `kv_store`（`>262_144` 字符溢出至 `xmusic_kv_blobs/`）与 `playlist_tracks` 关系表；
- 同步 Token 通过 Windows **DPAPI（`ProtectedData` / Credential Locker）** 加密存储；公网远端同步地址强制 `https://`；
- 设备注册上报 `platform: "windows"`，复用 Gzip REST + `ClientWebSocket` 30 秒心跳（`Authorization: Bearer <token>` 请求头鉴权）；
- 首次配对以 `baseRevision: 0` 合并歌单，已有云端设置优先。普通编辑停止 1.5 秒后上传，连续播放期间按 15 秒窗口合并统计。请求期间的编辑保留到下一次上传。
- `@xmusic_listening_stats_v1` 用于展示和备份，`@xmusic_listening_stats_local_v1` 单独保存本机累计和待确认的新增播放。服务端回滚改变 `statsEpoch` 后重置设备累计。旧版已同步的设备缺少独立累计，保留原统计快照，重新配对后只上传新增播放。
- 自定义音源同步默认关闭，可在「设置 → 云同步与备份」中开启。`user_apis` 使用 `apis`、`activeApiId` 和 `updatedAt`，包含脚本及订阅地址，仅建议在可信服务器和设备之间开启。
- 所有 Windows 本机配置（`windows.useSystemAccent`、`windows.backdropStyle`、`windows.minimizeToTrayOnClose`、`windows.outputDeviceId`、`windows.wasapiExclusive`、`windows.playMode`、`windows.progressEffect`、`windows.interfaceMotion`、`windows.updateChannel`）统一加 `windows.` 前缀严格排除同步。

### 3.4 NativeAOT 体积与性能纪律

- 编译参数：`<PublishAot>true</PublishAot>`、`<OptimizationPreference>Size</OptimizationPreference>`、`<CsWinRTAotOptimizerEnabled>true</CsWinRTAotOptimizerEnabled>`；
- XAML 全量使用编译期 `{x:Bind}`（禁止反射 `{Binding}`），JSON 全量使用 `System.Text.Json` Source Generator（`[JsonSerializable]`）；
- 裁剪多语种 PRI 资源，仅保留 `zh-CN` / `en-US`；
- 默认发布框架依赖版（~15–25 MB，自动引导安装共享 Windows App Runtime），并可选提供独立便携 Zip（~45–55 MB）；
- 后台零空转：窗口最小化、隐藏至托盘或沉浸播放页收起时停止 D3D11 流体背景和 Win2D 波形帧循环。

---

## 4. 自动更新与 CI/CD（三端路径隔离）

- **自动更新（Velopack）**：
   - 支持 `stable` / `dev` 双通道切换，切换会取消旧通道的检查和下载。安装交给当前通道的控制器，在用户选择重启更新或应用真正退出时执行，避免启动时自动安装其他通道的缓存包。
- **三端双向路径隔离**：
  - Android 流水线（`build-test.yml`、`dev-release.yml`、`release.yml`）已配置 `paths-ignore` 排除 `windows/**` 与 `.github/workflows/windows-*.yml`；
  - Windows 流水线仅监听 `windows/**` 或 `windows-v*` Tag，运行于 `windows-latest`，所有 Release 设置 `make_latest: false`（不影响 Android `releases/latest`）：
    1. **[windows-build-test.yml](../.github/workflows/windows-build-test.yml)**（PR `dev` 命中 `windows/**` 或手动触发）：执行 `check_l10n.py` → `dotnet test` → `fetch_sdk.ps1` → NativeAOT x64 发布验证；
    2. **[windows-dev-release.yml](../.github/workflows/windows-dev-release.yml)**（推送 `dev` 命中 `windows/**` 或手动触发）：自动递增 `windows-v<major>.<minor>.<patch+1>-dev.<N>`，打包发布 Velopack `Setup.exe`（含 `.sha256`），经共享并发组 `windows-feed` 更新 `releases.win-x64-dev.json` 与增量 `.nupkg`；
    3. **[windows-release.yml](../.github/workflows/windows-release.yml)**（推送非 dev Tag `windows-v*` 或手动触发）：打包正式版并更新 `releases.win-x64-stable.json` 与增量 `.nupkg`。

---

## 5. 演进里程碑（Roadmap）

| 阶段 | 核心交付范围 | 当前状态 |
| :--- | :--- | :---: |
| **M0：骨架、技术验证与自动更新闭环** | `windows/` 文档与工程骨架、`Xmusic.Core`（模型/设置/主题/DSP/FFT/SSRF 校验 + xUnit 单测）、WinUI 3 原型（Composition 弹簧系统、封面飞入沉浸页过渡、中英双语校验）、Velopack 双通道红点自动更新（CDN 代理 + GitHub 回退）与 CI 流水线 | 已完成 |
| **M1：核心播放与发现** | 完整接入 `xmusic_sdk_ffi.dll`（UniFFI C# 绑定 + TUN Fake-IP & 系统代理兼容 Fail-Closed SSRF `WindowsHostHttpClient`）+ WASAPI 共享/独占无锁后端 + MediaFoundation 流式解码 + `AudioStreamCache` + SMTC + Win2D 柔和波浪/频谱进度条 & 4-Orb 流体背景 + 聚合搜索/歌单广场/排行榜/悬浮队列 + 沉浸双栏同步双语歌词 + 官方图标 | 已完成 |
| **M2：曲库、同步与多源** | SQLite WAL 存储（含 `>256K` Blob 溢出）+ 6 模块双向云同步 + Windows DPAPI Token + `xmusic_all_v1` 备份恢复 + 我的曲库（红心收藏/自建歌单/听歌足迹/本地音乐扫描与拖拽）+ 中英实时切换 + 6 套品牌主题色 + 5 段参量 EQ 面板 + 多自定义源自动切源/熔断池 + 私人电台 + 歌曲评论抽屉 | 已完成 |
| **M3：桌面灵魂与微交互** | Win32 分层鼠标穿透桌面悬浮歌词（DWM 圆角 + 自由拖拽 + 穿透锁定）+ 原生系统托盘（右键菜单 + 关窗最小化托盘）+ 置顶 Mini Player + 全局热键（`Ctrl+Alt+Space/←/→/L`）+ `Ctrl+K` 命令面板 + `LikeBurst` / `JellyPill` / `EntranceGate` 微交互 | 已完成 |
| **M4：打包、自动化 UI 门禁与精调** | Velopack 单一 `Setup.exe` + 增量 Delta 更新（CDN 代理 + GitHub 回退）、84 个冗余语言包自动裁剪（仅保留 `en-US` / `zh-CN`）、`windows-latest` 自动化 UIA 冒烟测试 + 18 张双语实机截图门禁与 UI 卡顿看门狗（`app.log`） | 已完成 |
