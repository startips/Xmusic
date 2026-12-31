# Xmusic for macOS 系统架构与实施方案（ARCHITECTURE.md）

> 本文档定义 **Xmusic for macOS** 的纯原生工程架构、与现有 Android 端及 Go `sync-server` 的跨端数据契约、音频 DSP 管线方案，以及基于「本地 Mac + GitHub Actions」的构建、测试与发布闭环。

---

## 1. 架构目标与核心原则

1. **100% 苹果原生壳层 + 统一 Rust 音源底座，零重型跨端 UI 运行时**：
   - 不引入 Electron / WebView / Compose Multiplatform / FFmpeg 巨型依赖；全面采用 **Swift + SwiftUI + AppKit + CoreAudio/AVAudioEngine + Metal + libsqlite3 + URLSession**，底层音源插件与自定义源沙箱统一由跨平台 Rust SDK [startips/xmusic-sdk](https://github.com/startips/xmusic-sdk)（`wasmi` + `QuickJS-NG`，通过 UniFFI SwiftPM 引入）提供，延续 Android 端轻体量与瞬时启动的工程哲学。
2. **业务核与 macOS 壳层解耦（面向未来 iOS 端复用）**：
   - 将所有与桌面界面无关的业务逻辑下沉至本地 Swift Package **`XmusicCore`**（零 AppKit/UIKit 依赖），上层 **`XmusicMac`** 仅负责 macOS 界面、窗口、音频输出硬件适配与系统集成。未来若扩展 iOS/iPadOS 原生端，`XmusicCore` 可直接复用 95% 以上。
3. **与 Android 端及 `sync-server` 协议 100% 互通**：
   - 歌单、收藏、听歌统计、均衡器方案、不感兴趣规则、设置、自定义音源脚本与本地备份文件，与 Android 端无缝双向同步且互不污染本机专属配置。

---

## 2. 总体分层与模块划分

```mermaid
flowchart TD
    subgraph MacApp["XmusicMac (macOS App Target: SwiftUI + AppKit + Metal)"]
        Scenes["窗口与场景 (MainWindow / Settings / MiniPlayer / MenuBar / DesktopLyric NSPanel)"]
        Screens["视图层 (Search / SongList / Leaderboard / PrivateRadio / Library / ImmersivePlayer / CmdK)"]
        Shaders["Metal 渲染层 (FluidBgMetalView) + 播放条动效 (ProgressEffectLayer / CAShapeLayer)"]
        SysInt["系统集成 (MPNowPlayingInfoCenter / 全局快捷键 / DragDrop / DeepLink)"]
        AudioBack["音频后端实现 (CoreAudioEngineBackend + AVPlayerBackend 回退)"]
    end

    subgraph CorePkg["XmusicCore (本地纯 Swift Package, 零 AppKit/UIKit 依赖)"]
        Models["共享领域模型 (MusicTrack / LyricLine / AppSettings / DspConfig / PlayMode)"]
        SDKs["MusicSdkRegistry + XmusicNativeBridge (跨源匹配 / 宿主 SSRF HTTP 代理)"]
        UserApi["UserApiRepository (串联 Rust QuickJS-NG 沙箱与活跃源状态管理)"]
        Radio["PrivateRadioEngine + TasteProfileRepository (多通道本地召回与重排)"]
        Sync["XmusicSyncClient + KeychainSyncTokenStore + WebDav + BackupCodec"]
        Storage["XmusicStorageEngine (SQLite WAL + >256K 字符 Blob 溢出 + playlist_tracks 关系表)"]
        DspCore["XmusicDspEngine + AudioSpectrumAnalyzer + AudioStreamCache + LyricEngine"]
    end

    subgraph Shared["跨平台共享底座与后端"]
        RustSdk["startips/xmusic-sdk (Rust: wasmi 音源插件 + QuickJS-NG 沙箱 + UniFFI)"]
        SyncSrv["sync-server (现有 Go + SQLite + WebSocket 云同步服务端)"]
    end

    Scenes --> Screens
    Screens --> Shaders
    Screens --> AudioBack
    SysInt --> AudioBack
    AudioBack -. "无锁频谱缓冲" .-> Shaders
    AudioBack --> DspCore
    Screens --> SDKs
    Screens --> UserApi
    Screens --> Radio
    Screens --> Storage
    SDKs --> RustSdk
    UserApi --> RustSdk
    Sync --> Storage
    Sync <--> SyncSrv
```

### 目录结构约定

```text
macos/
├── README.md                       # macOS 模块入口与快速上手
├── DESIGN.md                       # 视觉与交互设计规范
├── ARCHITECTURE.md                 # 本文档：架构、契约与 CI 方案
├── version.json                    # macOS 独立基线版本号（version / build）
├── project.yml                     # XcodeGen 工程声明（CI 与本地统一生成 .xcodeproj）
├── Packages/
│   └── XmusicCore/                 # 零 UI 核心包（依赖 startips/xmusic-sdk SwiftPM）
│       ├── Package.swift
│       ├── Sources/XmusicCore/
│       │   ├── Models/             # MusicTrack, LyricInfo, AppSettings, DspConfig
│       │   ├── Storage/            # SQLite WAL 引擎、Playlist/Settings/Stats/BrowseCache 仓库
│       │   ├── Crypto/             # 加解密辅助工具与 Zlib 边界校验
│       │   ├── Lyric/              # LRC/QRC 解析与双语行内翻译合并
│       │   ├── MusicSdk/           # MusicSdkRegistry, XmusicNativeBridge, CrossSourceMatcher, SdkHttp
│       │   ├── Script/             # UserApiRepository（桥接 Rust QuickJS-NG 自定义源运行时）
│       │   ├── Radio/              # TasteProfileRepository 与 PrivateRadioEngine
│       │   ├── Sync/               # XmusicSyncClient (Gzip REST + WebSocket) 与 Keychain Token 存储
│       │   ├── Playback/           # PlayMode, AudioStreamCache, XmusicDspEngine, AudioSpectrumAnalyzer
│       │   └── Theme/              # XmusicColorEngine (6 种子色与对比度算法)
│       └── Tests/XmusicCoreTests/  # 单元测试 + 与 Android 对齐的 Golden Fixtures 测试
├── App/
│   ├── Sources/                    # XmusicMac SwiftUI/AppKit/Metal/CoreAudio 实现（AppModel/Desktop/Playback/Views/Visuals）
│   ├── Resources/                  # Localizable.xcstrings (zh-Hans/en)、Info.plist、XmusicMac.entitlements、Assets.xcassets
│   └── UITests/                    # XCUITest 多窗口/双语/亮暗色自动截屏回归套件
└── Scripts/                        # build_local.sh、check_l10n.py、package_dmg.sh
```

---

## 3. 核心子系统设计细节

### 3.1 音频播放与零 GC DSP 管线

通过 `AudioPlayerBackend` 协议解耦上层编排与音频引擎，当前已落地 **CoreAudio 主引擎 + AVPlayer 回退** 的双后端架构：

- **主后端：`CoreAudioEngineBackend`（`AVAudioEngine` + 原生解码 + 实时 DSP）**
  - **边听边存缓存（`AudioStreamCache`）**：基于共享 `URLSession` 下载与磁盘动态 LRU 缓存，支持正在播放/活跃文件淘汰保护（避免 0 MB 上限误删当前音频）、任务取消透传与 HTTP 快速失败（400/401/403/404/410/416 立即触发降级/换源）；
  - **代际防竞态与热插拔处理**：维护单调 `loadToken` / `decodeGeneration` 杜绝切歌叠播与 Seek 误跳曲；监听 `.AVAudioEngineConfigurationChange` 与 CoreAudio 输出设备列表变更，插拔耳机/USB DAC 时自动重建音频图恢复播放，当前输出设备被拔出/断开时自动暂停（主动切换输出设备不触发）；暂停态通过条件等待避免忙等，仅 `.playing` 态激活进度定时器；
  - **浮点 DSP 与实时频谱（`XmusicDspEngine`）**：在 `AVAudioSourceNode` 渲染管线中以 64-bit 内部精度零分配执行，参数与 Android [XmusicDspAudioProcessor.kt](../app/src/main/java/com/startips/xmusic/playback/dsp/XmusicDspAudioProcessor.kt) 100% 对齐，确保云同步的 `eq_profiles` 在两端听感一致：
    - 5 段参量 EQ 中心频点：**`60 / 230 / 910 / 3600 / 14000 Hz`**，`Q = 0.85`
    - 低频 Shelf 增强：`85 Hz`，`Q = 0.7071`
    - ReplayGain + 慢速 RMS 自适应响度均衡 + 立体声联动防削波限幅器（Ceiling `0.96`）+ 非有限采样 NaN 归零保护 + 原子 `resetEpoch` 状态重置
    - 1024-pt Radix-2 FFT 频谱分析（单回调批量提交单声道缓冲、无订阅者时零开销旁路、暂停态自动超时衰减）
  - **输出设备控制**：通过 `CoreAudioDeviceManager` 枚举并切换内置扬声器 / 耳机 / 外置 USB DAC。
  - **本地播放恢复**：播放中每 5 秒 checkpoint 并持久化当前歌曲、队列与进度到本地存储（`@macos_playback_recovery_v1`，不参与云同步），退出/睡眠时同步落盘；重启后以暂停态恢复歌曲与进度，点击播放从保存位置续播（临近结尾自动归零）。
- **回退后端：`AVPlayerBackend`**
  - 作为 CoreAudio 解码失败时的回退路径，共享同一音轨元数据但禁用重复注册 `MPRemoteCommandCenter`（由 `CoreAudioEngineBackend` 独占远程媒体键，避免双击/跳双曲），支持 `audioOutputDeviceUniqueID` 同步输出设备。

### 3.2 统一 Rust `xmusic-sdk` 底座与安全边界

- **跨端一致的音源与自定义源运行时**：
  - 通过 `Package.swift` 引入 [startips/xmusic-sdk](https://github.com/startips/xmusic-sdk)（`>= 0.2.0`，ABI v2），复用与 Android 完全一致的 `wasmi` 零 JIT 音源插件（`wy`/`kw`/`tx`/`kg`/`mg`、Ed25519 验签热更新、逐字歌词解密）与 `QuickJS-NG` 自定义源沙箱；
  - 进程内通过 `SharedNativeSdkBox` 共享单一 `XmusicSdk` 实例（含 `CrossSourceMatcher`），避免重复拉起第二份 WASM 运行时；
  - `UserApiRepository` 在专用串行队列上执行脚本加载/卸载，并通过 `loadToken` + `initWaiters` 杜绝快速切源导致的错位或永久挂起。
- **纵深安全边界（SSRF + ATS + 响应上限）**：
  - `ScriptURLValidator` 与 `AppleHostHttpClient` 实施 Fail-Closed 校验：仅允许 `http://` / `https://`，拒绝十六进制/八进制 IPv4、带 Zone-ID 的 IPv6、回环/私网/链路本地/CGNAT (`100.64.0.0/10`) / IPv6 ULA (`fc00::/7`) 与 `.local` / `.internal`；
  - 发起请求前及每次 3xx 重定向前调用 `getaddrinfo` 校验全部解析出的 IPv4/IPv6 地址，并遵循流式读取的 **16 MB 解压后字节上限**（`SdkHttp` 与 `AppleHostHttpClient` 共用持久化 `URLSession` 连接池）；
  - `macos/project.yml` 与 `macos/App/Resources/Info.plist` 同步收紧 ATS：`NSAllowsArbitraryLoads: false`、`NSAllowsLocalNetworking: true`、`NSAllowsArbitraryLoadsForMedia: true` + 最小必要音乐 CDN 域名例外。

### 3.3 本地存储与跨端云同步契约

- **SQLite WAL 混合引擎**：采用系统内置 `libsqlite3`（WAL 模式、`PRAGMA synchronous = NORMAL`、`busy_timeout = 5000`），数据库文件位于 `~/Library/Application Support/Xmusic/xmusic_kv.db`，沿用与 Android 相同的 `kv_store`（`>262_144` **字符**自动溢出至 `xmusic_kv_blobs/` 目录）与关系型 `playlist_tracks` 表；写入操作串行排队并在 `applicationWillTerminate` 同步排空，防止退出丢盘。
- **凭证与传输安全**：
  - 同步 Bearer Token 通过 `KeychainSyncTokenStore` 安全存储在 macOS Keychain（`kSecClassGenericPassword` + 非交互式 `LAContext`），并自动平滑迁移旧版明文存储在 `xmusic_kv.db` 中的 Token；
  - `XmusicSyncContract` 对非回环/非局域网远端同步地址强制要求 `https://`（拒绝公网明文 `http://` 传输 `SYNC_MASTER_KEY` 与 Token）。
- **直连 Go [sync-server](../sync-server/README.md) 6 模块双向同步**：
  - 设备配对上报 `platform: "macos"`，复用 Gzip REST + `URLSessionWebSocketTask` 30 秒心跳实时推送（**仅使用 `Authorization: Bearer <token>` 请求头鉴权**，不通过 URL 查询参数传递 Token）；
  - 客户端通过 FIFO 异步串行门闩 + `dirtyGen` 代际号防止推送在途修改被覆盖，支持 6 个模块：`playlists`、`listening_stats`（按设备分片汇总 + `statsEpoch` 回滚防双计）、`settings`、`eq_profiles`、`dislike_rules`、`user_apis`（含 `activeApiId` 3-way merge 与 `updatedAt` 持久化）；
  - **跨端配置隔离与 Forward Compatibility**：
    - `AppSettings` 读写远端 `settings` JSON 时原样保留未知字段（如 Android 专属键与 `"dynamic"` Material You 主题 ID）；JSON 序列化统一启用 `.sortedKeys` 与服务端规范化哈希对齐；
    - 本地排除同步表（`LOCAL_ONLY_SETTING_KEYS`）与 Android 精确对齐，并统一排除所有 `macos.*` 前缀键（`macos.useSystemAccent`、菜单栏歌词开关、主窗关闭隐藏策略、CoreAudio 输出设备 ID、全局快捷键绑定）；
    - `common.apiSource` 的跨端同步归属 `user_apis` 模块的 `activeApiId` 字段，不再污染仅同步 `settings` 的设备。

### 3.4 状态管理与性能边界

- 采用 Swift 5.10 `@Observable` 细粒度属性追踪，并将高频热点视图拆分为独立子 `View` 结构体（如播放器底栏、歌词视图、详情子视图），配合独立 `PlaybackProgressModel` 隔离高频进度刷新；
- **后台零空转**：监听 `NSWindow.didChangeOcclusionStateNotification`、窗口可见性变化与系统低电量通知；主窗口隐藏或被遮挡时暂停 Metal 流体背景与频谱刷新，隐藏 `DesktopLyricsPanel` / `MiniPlayerPanel` 时同步卸载宿主视图避免空转，并对跨显示器坐标做 `NSScreen.screens` 钳位。

---

## 4. 工程管理、测试体系与 GitHub Actions CI/CD

### 4.1 无冲突工程管理（XcodeGen）

- 仓库**不提交手写 `.xcodeproj/project.pbxproj`**，统一通过 [macos/project.yml](./project.yml) + [macos/Packages/XmusicCore/Package.swift](./Packages/XmusicCore/Package.swift) 描述目标、ATS、Entitlements、签名与资源；
- 修改 `Info.plist` / ATS / Entitlements 时须同步更新 `macos/project.yml`（CI 每次都会执行 `xcodegen generate` 重新生成）。

### 4.2 测试矩阵

| 测试类别 | 工具与内容 | 运行位置 |
| :--- | :--- | :--- |
| **核心单测 & Golden Fixtures** | `swift test`（跨端数据模型、同步合并与 Keychain/HTTPS 契约、SSRF/DNS 校验、双语 LRC、色彩引擎、DSP 稳定性与安全回归） | 本地 Mac / GitHub Actions (`macos-15-intel`) |
| **本地化 Key 一致性校验** | `python3 macos/Scripts/check_l10n.py` 校验 `Localizable.xcstrings` 中 `zh-Hans` 与 `en` 100% 键对齐 | 本地 / GitHub Actions |
| **工程编译验证** | `xcodegen generate` + `xcodebuild build`（`ARCHS=arm64`） | 本地 Mac / GitHub Actions (`macos-15-intel`) |
| **真机听感与硬件验收** | CoreAudio 设备热插拔、DSP 听感、120Hz Metal 流畅度、菜单栏/悬浮歌词、双端同步联调 | 本地 Mac 真机 |

### 4.3 GitHub Actions 流水线（已上线，与 Android CI 双向路径隔离）

- **双向路径隔离**：Android 端 `build-test.yml`、`dev-release.yml`、`release.yml` 均配置 `paths-ignore: ['macos/**', '.github/workflows/macos-*.yml']`；macOS 端流水线仅监听 `paths: ['macos/**']` 或 `macos-v*` Tag，互不干扰。
- **独立版本源**：[macos/version.json](./version.json) 维护独立 `version` / `build`，所有 macOS Release 均设置 `make_latest: false`，不影响 Android 的 `releases/latest` 与端内更新检测。
- **已配置的三套 Workflow**（运行于 `macos-26`，均已配置 `concurrency` 锁与安全 `env:` 参数传递）：
  1. **[macos-build-test.yml](../.github/workflows/macos-build-test.yml)**（PR 到 `dev` 命中 `macos/**` 或手动触发，避免日常推送 `dev` 重复占用 `macos-26` 构建机）：执行 `check_l10n.py` → `update_appcast.py` 单元测试 → `swift test` → `xcodegen generate` → `xcodebuild build`。
  2. **[macos-dev-release.yml](../.github/workflows/macos-dev-release.yml)**（推送 `dev` 命中 `macos/**` 或手动触发）：自动递增补丁位生成 `macos-v<major>.<minor>.<patch+1>-dev.<N>`，以单调提交数 `git rev-list --count HEAD` 作为 `CFBundleVersion`，注入 `XMUSIC_RELEASE_CHANNEL=dev` 与派生后的 `SUPublicEDKey`，打包发布 `Xmusic-macos-v*-macos-arm64.dmg`（Pre-release），并用 EdDSA 私钥签名后更新 `macos-appcast` Release 中的 `appcast.xml`（`dev` 通道）。
  3. **[macos-release.yml](../.github/workflows/macos-release.yml)**（推送非 dev Tag `macos-v*` 或手动触发）：支持 Ad-hoc 由内而外签名及接入 Apple Developer ID Secrets 后的公证装订流程，以单调提交数作为 `CFBundleVersion`、注入 `XMUSIC_RELEASE_CHANNEL=stable`，打包发布正式版 `.dmg` 与校验和，并更新 `macos-appcast` 中的 `appcast.xml`（默认 `stable` 通道）。
- **Sparkle 2 自动更新机制**：
  - 通过 SwiftPM 引入 `Sparkle 2.x`，以 `AppUpdaterController`（`SPUStandardUpdaterController` + 温和提醒代理）实现无打扰自动检查与红点提醒（侧边栏设置按钮、菜单栏弹窗与「关于」页更新卡片，与 Android 端保持一致），支持在设置中自由切换「稳定版 / 开发版」通道（`macos.updateChannel`，不参与云同步），并在启用后台自动下载时推迟至退出应用时安装以避免打断播放。
  - **一次性密钥配置**：使用 Sparkle 工具 `generate_keys`（或标准 32 字节 Ed25519 Seed Base64）生成密钥对，将私钥写入 GitHub Actions Secret `SPARKLE_ED_PRIVATE_KEY` 并离线备份；CI 会通过 `macos/Scripts/derive_sparkle_pubkey.swift` 自动派生并嵌入 `SUPublicEDKey`，使用 `sign_update --ed-key-file -` 从标准输入签名 DMG，经共享并发组 `macos-appcast` 串行合并上传 `appcast.xml`。
  - **打包签名**：`macos/Scripts/package_dmg.sh` 剥离非沙盒场景不需要的 `Sparkle.framework/.../XPCServices`，按由内而外顺序显式签名 `Autoupdate`、`Updater.app` 与 `Sparkle.framework`。

---

## 5. 演进里程碑状态（Roadmap）

| 阶段 | 核心交付范围 | 当前状态 |
| :--- | :--- | :---: |
| **M0：骨架与契约** | `macos/project.yml`、`XmusicCore` SwiftPM、Golden Fixtures、三套双向隔离 CI 流水线 | 已完成 |
| **M1：核心播放与音源** | 接入统一 Rust `xmusic-sdk`（`wasmi` + `QuickJS-NG`）、主窗口三区框架与悬浮播控岛 | 已完成 |
| **M2：全曲库与云同步** | 5 大音源 + 跨源匹配 + SQLite WAL 曲库 + 6 模块双向云同步 + Keychain Token + 本地音频托管目录扫描 | 已完成 |
| **M3：桌面灵魂体验** | LRC/QRC 逐字双语歌词 + Metal 4-Orb 流体背景 + 沉浸双栏播放页 + 菜单栏/悬浮歌词 + `⌘K` 命令面板 + 中英双语 100% 对齐 | 已完成 |
| **M4：发烧内核与发版** | `CoreAudioEngineBackend`（64-bit 浮点 DSP / 5 段 EQ / 1024-pt FFT / 热插拔恢复 / 输出设备选择）+ 私人电台 + 听歌足迹 + DMG 发版流水线 | 已完成（持续打磨与实机验收） |
