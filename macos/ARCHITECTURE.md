# Xmusic for macOS 系统架构与实施方案（ARCHITECTURE.md）

> 本文档定义 **Xmusic for macOS** 的纯原生工程架构、与现有 Android 端及 Go `sync-server` 的跨端数据契约、音频 DSP 管线方案，以及基于「本地 Mac + GitHub Actions」的构建、测试与发布闭环。

---

## 1. 架构目标与核心原则

1. **100% 苹果原生栈，零重型跨端运行时**：
   - 不引入 Electron / WebView / Compose Multiplatform / FFmpeg 巨型依赖；全面采用 **Swift + SwiftUI + AppKit + CoreAudio/AVAudioEngine + Metal + JavaScriptCore + libsqlite3 + URLSession**，延续 Android 端“~5 MB 级极致轻体量与瞬时启动”的工程哲学。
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
        Shaders["Metal 渲染层 (FluidMesh.metal / SpectrumCanvas / WavyScrubber)"]
        SysInt["系统集成 (MPNowPlayingInfoCenter / Carbon RegisterEventHotKey / DragDrop / DeepLink / Sparkle)"]
        AudioBack["音频后端实现 (Phase1: AVPlayer -> Phase2: CoreAudio + AVAudioEngine DSP/FFT)"]
    end

    subgraph CorePkg["XmusicCore (本地纯 Swift Package, 零 AppKit/UIKit 依赖)"]
        Coord["PlaybackCoordinator (队列 / 稍后播放 / 切源降级 / 自动跳歌 / 逐字歌词 / 睡眠定时 / 电台续流)"]
        SDKs["MusicSdkRegistry (wy / kw / tx / kg / mg + CrossSourceMatcher + QrcDecoder)"]
        UserApi["UserApiRuntime (JavaScriptCore 单队列沙箱 + user-api-preload.js + SSRF 校验 URLSession)"]
        Radio["PrivateRadioEngine + TasteProfileStore (5 通道本地召回与重排)"]
        Sync["XmusicSyncClient + LxSyncClient + WebDavClient + BackupCodec"]
        Storage["XmusicStorageEngine (SQLite WAL + >256K 字符 Blob 溢出 + playlist_tracks 关系表)"]
        Models["共享领域模型 (MusicTrack / LyricLine / AppSettings / DspConfig / ColorEngine)"]
    end

    subgraph Shared["仓库共享资产与后端"]
        Preload["user-api-preload.js & Golden Test Fixtures"]
        SyncSrv["sync-server (现有 Go + SQLite + WebSocket 云同步服务端)"]
    end

    Scenes --> Screens
    Screens --> Shaders
    Screens --> Coord
    SysInt --> Coord
    Coord --> AudioBack
    AudioBack -. "PCM 无锁频谱缓冲" .-> Shaders
    Coord --> SDKs
    Coord --> UserApi
    Coord --> Radio
    Coord --> Storage
    Sync --> Storage
    Sync <--> SyncSrv
    UserApi --> Preload
```

### 目录结构约定

```text
macos/
├── README.md                       # macOS 模块入口与快速上手
├── DESIGN.md                       # 视觉与交互设计规范
├── ARCHITECTURE.md                 # 本文档：架构、契约与 CI 方案
├── project.yml                     # XcodeGen 工程声明（CI 与本地统一生成 .xcodeproj）
├── Packages/
│   └── XmusicCore/                 # 零 UI 核心包（默认面向 macOS/iOS 跑 swift test；若需 Linux CI 须先隔离 Darwin 依赖）
│       ├── Package.swift
│       ├── Sources/XmusicCore/
│       │   ├── Models/             # MusicTrack, LyricInfo, AppSettings, DspConfig
│       │   ├── Storage/            # SQLite WAL 引擎、Playlist/Settings/Stats/BrowseCache 仓库
│       │   ├── Crypto/             # CommonCrypto/CryptoKit/Security (AES/RSA/MD5/QRC)
│       │   ├── MusicSdk/           # wy/kw/tx/kg/mg SDK 与 CrossSourceMatcher
│       │   ├── Script/             # JavaScriptCore 沙箱与 SSRF 安全 HTTP 客户端
│       │   ├── Radio/              # TasteProfile 与 5 通道 PrivateRadioEngine
│       │   ├── Sync/               # XmusicSyncClient (Gzip REST + URLSessionWebSocketTask)
│       │   ├── Playback/           # PlaybackCoordinator + AudioPlayerBackend 协议 + AudioSpectrumEngine
│       │   └── Theme/              # XmusicColorEngine (6 种子色与对比度算法)
│       └── Tests/XmusicCoreTests/  # 单元测试 + 与 Android 对齐的 Golden Fixtures 测试
├── App/
│   ├── Sources/                    # XmusicMac SwiftUI/AppKit/Metal/CoreAudio 实现
│   ├── Resources/                  # Localizable.xcstrings (zh-Hans/en)、FluidMesh.metal、AppIcon
│   └── UITests/                    # XCUITest 多窗口/双语/亮暗色自动截屏回归套件
└── Scripts/                        # 本地一键测试、截图归档与 DMG 打包脚本
```

---

## 3. 核心子系统设计细节

### 3.1 音频播放与零 GC DSP 管线（两阶段平滑演进）

为兼顾 MVP 快速出声与最终的发烧级音质/DSP 能力，将 `PlaybackCoordinator` 与底层播放实现通过极薄的 **`AudioPlayerBackend`** 协议解耦：

- **Phase 1（MVP 快速打通，M1–M2）**：`AVPlayerBackend`
  - 直接利用 macOS `AVPlayer` 原生支持 MP3 / AAC / ALAC / FLAC 流式播放与本地文件播放；
  - 需携带自定义 `Referer`/`User-Agent` 的音源通过 `AVURLAssetHTTPHeaderFieldsKey` 注入；淡入淡出优先调节 `player.volume` 渐变（避免 `AVAudioMix` 在远程音频流上失效），并留意缺少规范 MIME / `Content-Range` 的远程 FLAC 可能在 `AVPlayer` 失败（Phase 2 CoreAudio 彻底解决）；
  - 配合 `MPNowPlayingInfoCenter` 与下载文件离线直播，数天内跑通完整听歌闭环。
- **Phase 2（完全体发烧内核，M4）**：`CoreAudioEngineBackend`
  - **边听边存分段缓存**：基于 `URLSession` HTTP Range 分段请求 + 磁盘动态 LRU 缓存（复用 Android `DynamicLruCacheEvictor` 思路，对 400/401/403/404/410/416 快速失败触发换源）+ 下一曲 4MB 低优先级预取；
  - **零第三方解码器**：通过 CoreAudio `AudioFileStream` / `ExtAudioFile` 原生解码 FLAC / MP3 / AAC / ALAC / WAV 至 32-bit Float PCM；
  - **浮点 DSP 与实时频谱**：在 `AVAudioEngine` 渲染管线中执行 64-bit 内部精度零分配 DSP（参数与 Android [XmusicDspAudioProcessor.kt](../app/src/main/java/com/startips/xmusic/playback/dsp/XmusicDspAudioProcessor.kt) 100% 对齐，确保云同步的 `eq_profiles` 在两端听感一致）：
    - 5 段参量 EQ 中心频点：**`60 / 230 / 910 / 3600 / 14000 Hz`**，`Q = 0.85`
    - 低频 Shelf 增强：`85 Hz`，`Q = 0.7071`
    - ReplayGain + 慢速 RMS 自适应响度均衡 + 立体声联动防削波限幅器（Ceiling `0.96`）
    - 1024-pt Radix-2 FFT 无锁 SPMC 环形缓冲（无 UI 订阅者时零开销旁路）
    - **Golden 校验提示**：Android 端现有 `loudnessGain` 上限存在两处差异（`SettingsRepository.kt` 为 `0..1500`，`AudioEffectsRepository.kt` 为 `0..1200`），抽取跨端测试向量时须显式对齐边界。
  - **macOS 专属加分项**：支持应用内选择 CoreAudio 输出音频设备（内置扬声器 / 耳机 / 外置 USB DAC）以及可选输出采样率自动跟随。

### 3.2 自定义源沙箱（`JavaScriptCore` + SSRF 防护）

- **零额外依赖运行时**：使用苹果系统内置 `JavaScriptCore`（`JSContext`）替代 Android 的 QuickJS，全部 JS 执行绑定在单一专用串行队列（`DispatchQueue(label: "com.startips.xmusic.jsc")`）上，避免跨线程竞争。
- **共享同一份 `user-api-preload.js` 协议**：
  - 复用 [app/src/main/assets/script/user-api-preload.js](../app/src/main/assets/script/user-api-preload.js) 的初始化与调用协议（`spec/` 目录尚为规划中，后续提升至此共享）；
  - **JS → 原生桥接**（对齐 [QuickJsEngine.kt](../app/src/main/java/com/startips/xmusic/data/script/QuickJsEngine.kt)）：
    - `globalThis.__lx_native_call__(key, action, jsonData)`：action 为 **`init` / `showUpdateAlert` / `request` / `cancelRequest` / `response`**（注意 `inited` 与 `updateAlert` 是 JS 侧 `lx.send(...)` 的事件名，不是原生 action）；
    - 宿主注入工具函数均带 `__lx_native_call__` 前缀：`__lx_native_call__set_timeout`、`__lx_native_call__utils_str2b64`、`__lx_native_call__utils_hex2b64`、`__lx_native_call__utils_b642buf`、`__lx_native_call__utils_str2md5`、`__lx_native_call__utils_aes_encrypt`、`__lx_native_call__utils_rsa_encrypt`。
  - **原生 → JS 回调**：调用 preload 挂载的 `globalThis.__lx_native__(key, action, jsonData)`，action 为 **`__run_error__` / `__set_timeout__` / `request` / `cancelUserApiRequest` / `response`**。
  - **加解密兼容红线（必须用 Android Golden 向量验证）**：
    - `AES`：[user-api-preload.js](../app/src/main/assets/script/user-api-preload.js) 将 `aes-128-ecb` 映射为 `'AES'`，Android [AES.kt](../app/src/main/java/com/startips/xmusic/core/crypto/AES.kt) 执行 `Cipher.getInstance("AES")`，在 JCE/Conscrypt 下等价 **`AES/ECB/PKCS5Padding`（等同 PKCS7Padding），并非 NoPadding**；CBC 空 IV 默认补 16 字节全零，非空 IV 超长截断/不足补零，Base64 使用 MIME 容错解码；
    - `MD5`：`utils_str2md5` 需对齐 Android 端先做 `URLDecoder.decode` 再计算 MD5（对应 preload 里的 `encodeURIComponent`）；
    - `RSA`：`RSA/ECB/NoPadding` 对应 Apple `Security.framework` 的 `SecKeyAlgorithm.rsaEncryptionRaw`，须校验输入长度严格等于模长（必要时左侧补 `0x00`），并兼容 X.509 SPKI DER 公钥导入。
- **对等纵深安全边界**（对齐 [QuickJsHttpClient.kt](../app/src/main/java/com/startips/xmusic/data/script/QuickJsHttpClient.kt)）：
  - 仅允许 `http://` / `https://`；拦截 `localhost`、`.local`、`.internal`、回环/私网/链路本地/CGNAT (`100.64.0.0/10`) / IPv6 ULA (`fc00::/7`)；
  - 在 `URLSessionTaskDelegate.willPerformHTTPRedirection` 中对 3xx 重定向目标 URL 复验同一套规则；注意 `URLSession` 高层 API 难以像 OkHttp 网络拦截器那样直接校验直连 TCP peer IP（防 DNS rebinding 须权衡预解析/系统代理检测，或下沉 `Network.framework`），且本地代理（如 `127.0.0.1:7890`）须正常放行；
  - 遵循系统代理配置，并在响应流读取时按**解压后字节数**强制 **`16 MB` 体积上限**（防 gzip 炸弹）与超时取消（`URLSessionTask.cancel()`）。

### 3.3 本地存储与跨端云同步契约

- **SQLite WAL 混合引擎**：采用系统内置 `libsqlite3`（WAL 模式、`PRAGMA synchronous = NORMAL`、`busy_timeout = 5000`），数据库文件位于 `~/Library/Application Support/Xmusic/xmusic_kv.db`，沿用与 Android 相同的 `kv_store`（`>262_144` **字符**自动溢出至 `xmusic_kv_blobs/` 目录，非字节阈值）与关系型 `playlist_tracks` 表。
- **直连现有 Go [sync-server](../sync-server/README.md)**（零服务端破坏性改动即可开箱互通）：
  - 设备配对时上报 `platform: "macos"`（服务端上限 32 字节），复用 HTTPS Gzip REST + `URLSessionWebSocketTask` 30 秒心跳实时推送（鉴权支持 `Authorization: Bearer <token>` 请求头或 `?token=` 查询参数）；
  - 完整接入现有 6 个模块：`playlists`、`listening_stats`、`settings`、`eq_profiles`、`dislike_rules`、`user_apis`（与 Android `DEFAULT_ENABLED_MODULES` 一致，默认启用前 5 个，`user_apis` 默认关闭）；
  - **跨端配置隔离规则（Forward Compatibility）**：
    - 解析与回写远端 `settings` JSON 时，**必须保留未知字段原样透传**（Android `SettingsRepository.kt` 的 `mergeSettingsJson` 与 `mergeRemoteSettingsPreservingLocal` 均已核实支持保留未知字段）；
    - macOS 本地排除同步表（`LOCAL_ONLY_SETTING_KEYS`）**必须与 Android 端精确对齐**（因为服务端 `MergeSettings` 在有 `base` 快照时会删除本地缺失且远端未改的键）：
      - 精确沿用 Android 集合：`desktopLyric.enable`、`desktopLyric.isLock`（注意 `desktopLyric.textSize` 会同步，**不要**按 `desktopLyric.*` 通配排除）、`player.cacheSize`、`common.isEnableUserApiLog`、`common.isEnableSyncLog`、`car.mode`、`car.uiScalePercent`、`car.keepScreenOn`、`car.ignoreAudioFocus`；
      - `common.apiSource` 仅在 `user_apis` 同步模块启用时参与导出与合并；
      - 统一排除所有 `macos.*` 前缀键（`macos.useSystemAccent`、菜单栏歌词开关、主窗关闭隐藏策略、CoreAudio 输出设备 ID、全局快捷键绑定）。

### 3.4 状态管理与性能边界

- 采用 Swift 5.9+ `@Observable` 细粒度属性追踪（天然避免全局粗粒度重绘），并延续 Android 端的**高频进度隔离原则**：
  - `PlaybackStateModel`（低频：当前曲目、队列、播放态、音质、歌词列表、电台态）；
  - `PlaybackProgressModel`（高频：当前秒数、缓冲进度、活跃逐字进度），仅由进度条与歌词视图订阅。
- **后台零空转**：监听 `NSWindow.didChangeOcclusionStateNotification` 与电源低电量通知，窗口不可见时暂停 Metal 流体渲染与频谱定时器。

---

## 4. 工程管理、测试体系与 GitHub Actions CI/CD

### 4.1 无冲突工程管理（XcodeGen）

- 仓库**不提交手写 `.xcodeproj/project.pbxproj`**，统一通过 `macos/project.yml`（XcodeGen）+ `macos/Packages/XmusicCore/Package.swift` 描述目标、权限（Entitlements）、签名与资源；
- 本地与 CI 均通过 `xcodegen generate` 生成工程，彻底避免协作与 AI 增量提交时的工程文件冲突。
- **权限与安全基线（M0 定稿）**：明确是否开启 App Sandbox 与 Hardened Runtime；若开启沙箱，须配置 `com.apple.security.network.client`、用户选取文件/文件夹的 Security-Scoped Bookmarks（用于拖入本地音乐目录后重启可访问），并验证 Hardened Runtime 下 `JavaScriptCore` 与嵌套 Sparkle 组件的 Entitlements（如是否需要 `allow-jit` / `disable-library-validation`）。全局快捷键采用 Carbon `RegisterEventHotKey`，无需辅助功能（Accessibility）权限。

### 4.2 测试矩阵（本地 Mac + GitHub Actions，无须远程云 Mac 服务器）

| 测试类别 | 工具与内容 | 运行位置 |
| :--- | :--- | :--- |
| **核心单测 & Golden Fixtures** | `swift test`（5 大音源加解密向量、QRC 解码、跨源匹配、`MusicTrack` JSON 互转、同步合并、色彩引擎、DSP 系数） | 本地 Mac / GitHub Actions (`macos-latest`) |
| **本地化 Key 一致性校验** | 脚本校验 `Localizable.xcstrings` 中 `zh-Hans` 与 `en` 文案 100% 完整无缺漏 | GitHub Actions（PR 必过） |
| **自动化 UI 与截屏回归** | **XCUITest**：遍历 3 档窗口尺寸（`960×640`、`1280×800`、`1600×960`）× 中英双语（`-AppleLanguages`）× 浅色/深色外观；PR 必过项走 **Mock/离线数据源**，在线源（`https://m-api.ceseet.me/script`）烟测拆至手动/定时任务防外网波动；每页调用 `XCUIScreen.main.screenshot()` 归档 Artifact | 本地 Mac & GitHub Actions (`macos-latest`) |
| **真机听感与硬件验收** | 音频输出设备、DSP 听感、120Hz Metal 流畅度、菜单栏歌词与全局热键 | 本地 Mac 真机 |
| **双端云同步联调** | 本地 Mac ↔ 现有 `sync-server` ↔ Android 真机/Redroid 互测三方合并与统计分片 | 本地 Mac + 现有 Android 环境 |

### 4.3 GitHub Actions 流水线规划（与 Android CI 双向路径隔离）

- **Android 端隔离**：现有 `build-test.yml`、`dev-release.yml`、`release.yml` 均配置 `paths-ignore: ['macos/**']`，避免纯 macOS 改动无差别触发 Android 构建或发布 `-dev` 包。
- **独立版本与 Tag 约定**：macOS 建议维护独立版本源（如 `macos/version.json`，同步生成 `CFBundleShortVersionString` / `CFBundleVersion`），Tag 使用 `macos-v<ver>` 与 `macos-v<ver>-dev.<N>`，避免与 Android 共用 `publish/version.json` 及 `v<ver>` Tag 冲突。
- 后续在 `.github/workflows/` 新增三套 macOS Workflow（注：`spec/` 为规划中共享目录，创建后再纳入监听）：

1. **`macos-build-test.yml`**（PR 触发，限定 `paths: ['macos/**']`）：
   - 运行在 `macos-latest`（Apple Silicon）：`xcodegen generate` → `swift test` → 双语 Key 校验 → `xcodebuild build CODE_SIGNING_ALLOWED=NO` → 离线/Mock 核心 XCUITest 并上传截图 Artifact。
2. **`macos-dev-release.yml`**（推送 `dev` 且改动 `macos/**` 触发，或手动 `workflow_dispatch`）：
   - 构建 Apple Silicon (`arm64`) 预发布版 `Xmusic-v<ver>-dev.<N>-macos-arm64.dmg`，发布为 GitHub Pre-release。
3. **`macos-release.yml`**（打 `macos-v*` Tag 或手动触发，或推送 `master` 且改动 `macos/**` 触发）：
   - **免费/早期阶段（Ad-hoc 签名）**：**由内而外逐个签名**（embedded Framework/XPC/Helper → `.app`，禁用 `codesign --deep` 以免破坏 Sparkle 等嵌套签名）+ 打包 `.dmg` + 生成 SHA256/MD5（Release 正文附首次打开说明）；
   - **正式公证阶段（接入 Apple Developer ID Secrets 后零代码切换）**：自动导入 Base64 `.p12` 证书至临时 Keychain → Hardened Runtime 由内而外签名 → `xcrun notarytool submit --wait` 苹果公证 → `xcrun stapler staple` 装订票据 → （可选）Sparkle EdDSA 签名生成 `appcast.xml`。

---

## 5. 分阶段开发里程碑（Roadmap）

| 阶段 | 核心交付范围 | 验收标准（Definition of Done） |
| :--- | :--- | :--- |
| **M0：骨架与契约** | `macos/project.yml`、Entitlements 基线、`XmusicCore` SwiftPM 初始化、抽取 Android 端 Golden Test Fixtures、`macos-build-test.yml` 绿灯（Android CI 已配 `paths-ignore: ['macos/**']`） | 本地与 GitHub `macos-latest` 均可一键 `swift test` + `xcodebuild build` 通过 |
| **M1：最小可听原型** | `JavaScriptCore` 跑通 `user-api-preload.js`、移植 `wy` + `tx` 音源、`AVPlayerBackend`、主窗口三区框架（搜索 + 列表 + 悬浮玻璃播控岛） | 导入在线测试源后可完成搜索、解析并流畅播放，支持 `Space` / 媒体键控播 |
| **M2：全曲库与云同步** | 补齐 `kw`/`kg`/`mg` 音源 + `CrossSourceMatcher` + 歌单广场/排行榜 + SQLite 曲库 + **接入 `sync-server` 6 模块同步** + 拖拽导入本地音频/备份 | 输入配对码后手机歌单、收藏、自定义源与听歌统计秒级同步至 Mac，且不污染双方本机设置 |
| **M3：桌面灵魂体验** | LRC/QRC 逐字歌词 + Metal 4-Orb 流体背景 + 沉浸双栏播放页 + 菜单栏滚动歌词 + 无边框置顶悬浮歌词窗 + `⌘K` 命令面板 + 中英双语 | 本地与 GitHub XCUITest 通过 3 尺寸 × 双语 × 亮暗色截屏验收，后台窗口遮挡零 CPU 空转 |
| **M4：发烧内核与发版** | `CoreAudioEngineBackend`（5 段参量 EQ + ReplayGain/AGC + 1024-pt 频谱 + 边听边存 LRU + 输出设备选择）+ 私人电台 + 听歌足迹报表 + DMG 发版流水线 | 与 Android 端同 EQ 方案听感对齐，完整跑通 Stable/Dev 双通道 DMG 构建与发布 |
