# Xmusic v4.0 纯 Kotlin + Jetpack Compose 重构方案

> 文档状态：待审阅（仅方案沉淀，尚未创建分支或改动代码）  
> 基准版本：`dev` 分支（v3.2.0，`versionCode: 90`）  
> 目标架构：**纯原生 Kotlin 2.1+ / Jetpack Compose + Material 3 Expressive（彻底去 React Native）**

---

## 一、重构背景、卡顿根因与已锁定架构决策

### 1.1 为什么会出现「Pixel 偶发丢帧、国产安卓经常卡顿」？

结合当前仓库代码审计，卡顿与丢帧并非单点 UI 写得慢，而是 **React Native 0.73 老架构在交互与系统调度上的结构性瓶颈**：

1. **老架构异步 JSON Bridge（[gradle.properties](file:///home/ubuntu/Xmusic/android/gradle.properties#L38)）**
   - `newArchEnabled=false` 仍在走旧版异步序列化桥接。列表快滑、切歌更新封面/配色、进度条秒级刷新、歌词滚动都需要经过 **Android UI 线程 ↔ Yoga 布局线程 ↔ Hermes JS 线程** 三方接力，极易突破 120Hz 屏幕 `8.33ms` 帧预算，导致即使在 Pixel 上也会偶发丢帧。
2. **M3E 标志性圆角形变与色彩动画被迫跑在 JS 线程**
   - [m3.ts](file:///home/ubuntu/Xmusic/src/theme/m3.ts#L372-L377) 中的 `M3Motion.shapeMorph` 与 [useAnimateColor.ts](file:///home/ubuntu/Xmusic/src/utils/hooks/useAnimateColor.ts#L21) 使用了 `useNativeDriver: false`。老架构原生动画驱动不支持 `borderRadius`、`flex`、宽度或颜色插值，每次按压 `ExpressiveButton`、`ExpressiveIconButton`、`ExpressiveButtonGroup`、`ExpressiveSwitch`、`SpringControlButton`，每一帧都在 JS 线程算值并跨 Bridge 触发布局/重绘。
3. **国产 ROM 调度策略放大跨线程延迟**
   - HyperOS / ColorOS / OriginOS / MagicOS 等系统高度依赖主线程 `Choreographer` 帧信号与原生控件触摸反馈来决定 LTPO（1Hz–120Hz）升频与 CPU 大核调度。当动画计算和滚动决策都在 Hermes 后台线程时，系统容易误判为低负载而降频或锁在 60/90Hz，体感粘滞。
4. **原生底座与 RN 界面双向绕圈**
   - ExoPlayer、DSP、频谱分析、QuickJS 自定义源、封面取色明明都在 Kotlin 原生层，但每次事件和状态更新都得先打包成 `WritableMap` 过 Bridge 给 JS，React Diff 完再过 Bridge 指挥原生 View 重绘。

### 1.2 已锁定的 3 项核心决策

| 决策维度 | 锁定方案 | 说明 |
| :--- | :--- | :--- |
| **分支与演进方式** | **新建独立分支 `compose-v4`** | 在仓库内新建 `compose-v4` 分支重塑为纯原生 Android 工程；`dev` / `master` 保持 v3 RN 稳定线；开发时可通过 `git show dev:<path>` 随时对照旧实现。 |
| **5 大内置音源 SDK** | **一步到位纯 Kotlin 重写** | 用 Kotlin（`OkHttp` + `kotlinx.serialization`）重写 `src/utils/musicSdk` 下的 `kw` / `kg` / `tx` / `wy` / `mg`（共 56 个核心文件 / 8,724 行），彻底去 RN；原生 **QuickJS（`QuickJsEngine.kt`）保留用于运行用户导入的在线自定义源脚本**（如 `https://m-api.ceseet.me/script`）。 |
| **最低 Android 版本** | **`minSdk = 26`（Android 8.0+）** | 保持 `targetSdk = 35`、`compileSdk = 36`、JDK 17，彻底卸载 Android 5/6/7 历史包袱，精简存储权限与多媒体兼容分支。 |

### 1.3 重构预期收益与验收目标

- **流畅度**：消除跨桥序列化与 JS 驱动动画，Compose UI + 原生交互在 Pixel 与国产 120Hz 机型均稳定贴近满帧。
- **包体与冷启**：移除 `react-android`、`hermes-android`、`react-native-navigation`、`yoga` 及 JS Bundle，显著压缩 APK 体积与冷启动耗时。
- **零数据损失**：完整复用现有 `xmusic_kv.db`（`XmusicStorageEngine`）及签名/包名，v3.x 老用户可直接覆盖升级。

---

## 二、现有 14,672 行原生 Kotlin 资产盘点与解耦清单

仓库内 `android/app/src/main/java/cn/toside/music/mobile/` 已积累 **14,672 行原生代码**，是本次低风险跃迁的核心底座。按对 `com.facebook.react` / `com.reactnativenavigation` 的依赖程度分为三类：

### A 类：零 React 依赖，直接复用（31 个 `.kt` 文件）

这些模块已经是纯粹的现代 Kotlin/Android 实现，几乎无需改写逻辑即可直接并入 `compose-v4`：

- **播放与音频内核（`player/`）**：`XmusicPlaybackService.kt`、`XmusicPlayerController.kt`、`PlaybackRecoveryStore.kt`、`cache/PlayerMediaCache.kt`、`session/XmusicMediaNotificationManager.kt`、`dsp/XmusicDspAudioProcessor.kt`、`dsp/XmusicDspConfig.kt`、`dsp/AudioSpectrumEngine.kt`（Media3 ExoPlayer `1.8.0` + 64 位浮点 DSP + PCM FFT）。
- **持久化存储（`storage/`）**：`XmusicStorageEngine.kt`（SQLite WAL + `playlist_tracks` 增量表 + >256K 溢出 `.dat` 文件）。
- **封面、歌词与加解密**：`artwork/CoverArtworkRepository.kt`、`lyric/LyricPlayer.kt`、`crypto/AES.kt`、`crypto/RSA.kt`、`cache/CacheUtils.kt`、`core/ModuleCoroutineScope.kt`。
- **自定义源底座（`userApi/`）**：`QuickJsConsole.kt`、`QuickJsHttpClient.kt`。
- **桌面微件（`widget/`）**：`XmusicCapsuleWidgetProvider.kt`、`XmusicCardWidgetProvider.kt`、`XmusicWidgetActionReceiver.kt`、`XmusicWidgetUpdater.kt`。
- **原生视觉与工具（`view/`、`splash/`、`utils/`）**：`FluidBgView.kt`、`WavyProgressView.kt`、`SpectrumView.kt`、`SolidHeartView.kt`、`LinearGradientView.kt`、`DitherNoiseShader.kt`、`EdgeToEdgeModalView.kt`、`XmusicSplashOverlay.kt`、`BatteryOptimizationUtil.kt`、`NotificationPermissionUtil.kt`。

### B 类：轻量剥离 React 依赖（10 个原生 Helper）

以下文件仅因历史需要引用了 `ReactApplicationContext`、`WritableMap`/`ReadableMap` 或 `Promise` 来与 JS 通信，可按一对一映射直接纯 Kotlin 化：

| 现文件 | 当前 React 依赖 | 纯 Kotlin 目标改造 |
| :--- | :--- | :--- |
| [XmusicPlayerEventBus.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/player/XmusicPlayerEventBus.kt) | `ReactApplicationContext`、`Arguments`、`WritableMap` | 改为 `MutableSharedFlow` / `StateFlow` 强类型事件流（`PlaybackStateEvent`、`AudioFormatSnapshot`、`RemoteSeek` 等） |
| [QuickJsEngine.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/userApi/QuickJsEngine.kt) | `ReactApplicationContext`、`Arguments`、`sendJsEvent` | 仅注入 `Context`，事件通过 Kotlin `SharedFlow` / 挂起回调发出；完整保留 `assets/script/user-api-preload.js` 沙箱与 `QuickJsHttpClient` |
| [CoverPaletteExtractor.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/artwork/CoverPaletteExtractor.kt) | `WritableMap`（仅 `toWritableMap()`） | 删除 `toWritableMap()`，直接返回 `CoverPaletteResult` 数据类 |
| [SplashThemeStore.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/splash/SplashThemeStore.kt) | `ReadableMap` / `ReadableType` | 改为接收强类型 `SplashThemeSnapshot` 数据类写入 `SharedPreferences` |
| [Lyric.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/lyric/Lyric.kt) | `ReactApplicationContext`、`Arguments`、`sendJsEvent` | 改为输出 `StateFlow<LyricLineState>` / 回调供蓝牙 AVRCP 与桌面微件消费 |
| [XmusicHttpClients.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/net/XmusicHttpClients.kt) | `ReactCookieJarContainer`（仅 `createReactNativeClient()`） | 删除 `createReactNativeClient()`，保留共享 `ConnectionPool` 的 `baseClient`、`mediaClient`、`quickJsClient`、`downloadClient`、`artworkClient` |
| `DevicePermissionHelper.kt` | `ReactApplicationContext`、`Promise` | 改为基于 `ActivityResultContracts` + 协程 `suspend` 的原生权限/APK 安装器 |
| `NativeDownloadHelper.kt` | `ReactApplicationContext`、`ReadableMap`、`sendJsEvent` | 改为纯 OkHttp 协程下载器 + `Flow<DownloadProgress>` |
| `PosterShareHelper.kt` | `ReactApplicationContext`、`UIManagerModule`、`Promise` | 使用 Compose `GraphicsLayer.toImageBitmap()` 离屏生成海报并直接通过 `FileProvider`/`MediaStore` 分享保存 |
| `SystemUiHelper.kt` | `ReactApplicationContext`、`UiThreadUtil`、`Promise` | 系统栏亮暗与沉浸式由 Compose `enableEdgeToEdge()` 接管；保留震动反馈（`VibratorManager`/`VibrationEffect`）与屏幕/Display 监听 |

### C 类：直接移除的 RN 桥接与前端残留

- **Kotlin 桥接层**：所有 `*Module.kt`、`*Package.kt`、`*ViewManager.kt`、`ReactBridgeExt.kt`；以及被 Compose 原生能力替代的 `AlphaFadeView.kt`、`EdgeSwipeView.kt`、`FadeImageView.kt`。
- **资源与配置残留**：`res/drawable/rn_edit_text_material.xml`、`res/values/styles.xml` 与 `values-v29/styles.xml` 中的 `rn_edit_text_material`、`Theme.FullScreenDialog` 注释，以及 `proguard-rules.pro` 中的 `com.reactnativenavigation` 保留规则。
- **JS/RN 工程文件**（仅在 `compose-v4` 分支移除）：`src/`、`node_modules/`、`package.json`、`package-lock.json`、`babel.config.js`、`metro.config.js`、`tsconfig.json`、`.eslintrc.cjs`、`dependencies-patch.js`、`index.js`、`shim.js`、`app.json`（保留 `publish/` 版本元数据或按需迁移）。

---

## 三、v4.0 纯原生目标架构与技术选型

### 3.1 应用标识与升级兼容性（严禁破坏）

- `applicationId`: `"com.startips.xmusic"`
- `namespace`: `"cn.toside.music.mobile"`
- `MainActivity`: `cn.toside.music.mobile.MainActivity`（保证 `adb am start -W -n com.startips.xmusic/cn.toside.music.mobile.MainActivity` 与外部快捷方式无感兼容）
- **签名体系**：沿用现有 `keystore.properties` 与 `-PMYAPP_UPLOAD_*` Release 签名配置，确保老版本覆盖安装不触发签名冲突。

### 3.2 核心技术栈选型

| 层次 | 选型 | 理由 |
| :--- | :--- | :--- |
| **构建与语言** | Gradle `8.10+` / AGP `8.7+` / Kotlin `2.1+` + Compose Compiler Plugin | 彻底摆脱 RN 0.73 对 Kotlin `1.9.24` 的死锁，启用 Strong Skipping 模式 |
| **UI 与动效** | Jetpack Compose BOM + `material3`（含 Expressive 特性）+ `SharedTransitionLayout` | 原生 120Hz 渲染、真弹簧物理动效、封面→详情页共享元素过渡、预测性返回（Predictive Back） |
| **导航与自适应** | Navigation Compose（类型安全 `@Serializable` Route）+ `WindowSizeClass` | 原生横屏/平板自适应布局，替代 `react-native-navigation` |
| **图片加载** | Coil 3（接入现有 `XmusicHttpClients.artworkClient`） | Kotlin 协程原生、内存/磁盘缓存完善、与 Compose 无缝配合，替代 Glide + RN Image 双栈 |
| **网络与序列化** | OkHttp `4.12` + `kotlinx-serialization-json` | 零反射高速 JSON 解析，共享连接池 |
| **并发与依赖注入** | Kotlin Coroutines (`StateFlow` / `SharedFlow`) + **轻量手动 `AppGraph` 容器** | 编译速度远快于 Hilt/KAPT，且与现有 `XmusicPlayerController` 单例生态契合 |
| **音频与自定义源** | Media3 `1.8.0`（保留）+ QuickJS `2.4.0`（保留，仅运行外部自定义源） | 零音频核心回归风险 |
| **性能加速** | `:baselineprofile` 模块 + `androidx.profileinstaller` + R8 Full Mode | 预编译 Compose 与列表热路径，消除首次启动与初滑卡顿 |

### 3.3 工程目录建议与分层架构

```text
app/src/main/java/cn/toside/music/mobile/
├── MainActivity.kt               # enableEdgeToEdge + Compose 根容器 + Splash 衔接
├── XmusicApplication.kt          # 初始化 AppGraph、Coil、Media3、Crash 处理
├── core/                         # AppGraph、DispatcherProvider、Result/Error、日志、Locale
├── data/
│   ├── storage/                  # 复用 XmusicStorageEngine + 类型化 Repository（歌单/设置/播放状态/搜索历史）
│   ├── musicsdk/                 # 纯 Kotlin 5 大音源实现
│   │   ├── common/               # MusicPlatformSdk 接口、Http 封装、Crypto/Zlib 工具、统一模型
│   │   ├── kw/ | kg/ | tx/ | wy/ | mg/
│   ├── userapi/                  # 剥离 RN 后的 QuickJsEngine + 自定义源调度与自动换源
│   ├── player/                   # 复用 Media3 引擎 + 播控队列/模式/定时退出状态机
│   ├── lyric/                    # 复用 LyricPlayer + 逐字/翻译/罗马音解析与桌面歌词状态
│   ├── artwork/                  # CoverArtworkRepository + CoverPaletteExtractor
│   ├── local/                    # MediaStore / 扫描管理目录 + 音频标签读写
│   ├── stats/                    # 本机听歌统计与排行聚合
│   ├── sync/                     # LX 同步客户端协议
│   └── backup/                   # WebDAV + 歌单导入/导出（lxmc/json）
├── ui/
│   ├── theme/                    # 1:1 对齐 DESIGN.md：M3E 种子色生成、5 级表面色、M3Motion、Haptics
│   ├── components/m3e/           # ExpressiveButton、ExpressiveIconButton、ExpressiveButtonGroup、ExpressiveSwitch、SegmentedCard
│   ├── components/player/        # 悬浮 PlayerBar、WavyProgressBar（Compose/AndroidView）、SpringControlButton、Spectrum
│   ├── components/list/          # 统一歌曲行、Badge、MultiSelectBar、加载骨架/空状态
│   ├── shell/                    # 竖屏 4-Tab BottomNavBar / 横屏 Aside Rail + 全局弹窗调度
│   ├── screen/
│   │   ├── home/                 # 搜索、歌单广场、排行榜、我的列表（收藏/自建/历史）
│   │   ├── detail/               # 歌单详情、评论页、全屏 PlayDetail（共享元素 + 歌词 + 频谱）
│   │   └── setting/              # 分组设置项（常规/主题/播放/自定义源/同步备份/关于更新）
│   └── dialog/                   # 均衡器 DSP、听歌统计 & 海报分享、歌单编辑、定时退出、歌曲菜单
├── widget/                       # 复用 4 个桌面微件，绑定新事件流
└── splash/                       # 复用原生冷启闪屏，过渡到 Compose 首帧
```

**工程根目录结构建议**（待确认项 1）：推荐在 `compose-v4` 分支直接将 Gradle 工程提升到仓库根目录（标准 Android Studio 结构，不再套一层 `android/`），`build.gradle.kts` / `settings.gradle.kts` 使用 Gradle Version Catalog（`libs.versions.toml`）统一管理版本。

---

## 四、5 大核心技术难点专项方案

### 专项 1：5 大内置音源 SDK（8,724 行）纯 Kotlin 重写蓝图

现 JS 音源分布在 `src/utils/musicSdk/`，共计 **56 个核心文件（8,724 行）**。重写采用 **「统一抽象 + 分平台加密对拍」** 策略：

1. **统一契约 `MusicPlatformSdk`**：
   - 方法覆盖：`searchMusic`、`searchSongList`、`searchTip`、`hotSearch`、`getLeaderboards`、`getLeaderboardDetail`、`getSongListTags`、`getSongLists`、`getSongListDetail`、`getLyric`、`getComment`、`getPic`、`getMusicInfo`。
   - **协程级取消**：基于 OkHttp `suspendCancellableCoroutine`（在 `invokeOnCancellation` 立即 `call.cancel()`），从根源彻底杜绝 JS `request.js` 中取消与超时混淆导致的残留请求与串歌问题。
2. **各平台硬核算法迁移清单**：

| 平台 | 现 JS 规模 | 核心加密 / 解密算法 | Kotlin 迁移方案 |
| :--- | :--- | :--- | :--- |
| **wy（网易云）** | 11 文件 / 1,459 行 | `weapi`（双层 AES-CBC + 无填充 RSA）、`eapi`（AES-ECB + MD5）、`linuxapi` | 直接复用现有 [AES.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/crypto/AES.kt) 与 [RSA.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/crypto/RSA.kt)，封装 `WyCrypto.kt` |
| **tx（QQ 音乐）** | 11 文件 / 1,898 行 | `qrcDecode`（Triple-DES 解密 + Zlib 解压逐字 QRC 歌词）、`tx/utils/crypto` 签名 | JVM 标准 `DESede` Cipher + `java.util.zip.Inflater` 实现 `QrcDecoder.kt` |
| **kg（酷狗）** | 10 文件 / 1,785 行 | `vendors/infSign.min.js` 请求签名算法 + KRC 逐字歌词解密（4 字节头校验 + 16 字节循环密钥 XOR + Zlib 解压） | **重点攻关**：将 `infSign.min.js` 逐函数等价移植为纯 Kotlin `KgSignature.kt` + `KrcDecoder.kt` |
| **kw（酷我）** | 12 文件 / 1,748 行 | `decodeLyric`（`yeelion` 密钥 XOR + Zlib 解压 LRC/LRCX）、`album`/`tipSearch` | `KwLyricDecoder.kt`（纯字节 XOR + `Inflater`） |
| **mg（咪咕）** | 12 文件 / 1,427 行 | `mrc.js` 逐字歌词解密 + `songId` 映射与分段接口 | `MrcDecoder.kt` + `MgSdk.kt` |

3. **强门禁测试（防止重写引入暗病）**：
   - 为每个平台编写 **JVM 单元测试**：
     1. 加密向量黄金对拍测试（同一输入在 JS 与 Kotlin 产出的请求密文/签名 100% 字节一致）；
     2. 真实密文样本歌词解密测试（QRC / KRC / KW / MRC）；
     3. 真实响应 JSON 解析回归测试；
     4. 可选环境变量开关的真网 Smoke Test（人工联调验证可用性）。

### 专项 2：老用户本地数据零丢失迁移（v3.x → v4.0）

- 直接复用 [XmusicStorageEngine.kt](file:///home/ubuntu/Xmusic/android/app/src/main/java/cn/toside/music/mobile/storage/XmusicStorageEngine.kt) 与同一个数据库文件 `xmusic_kv.db`（`DB_VERSION = 3`、`kv_store`、`playlist_tracks`、`xmusic_kv_blobs/`），**不重建、不改表名**。
- 完整兼容历史 Key 前缀（对齐 [constant.ts](file:///home/ubuntu/Xmusic/src/config/constant.ts#L41-L80)）：
  - 歌单体系：`@user_list`、`@list__default`、`@list__love`、`@list__temp`、`@list__download`、`@list__<id>`（自动走 `playlist_tracks` 关系表）；
  - 配置与播放：`@setting_v1`、`@play_info`、`@view_prev_state`、`@font_size`、`@dislike_list`、`@search_history_list`；
  - 自定义源与同步：`@user_api__*`、`@sync_auth_key`、`@sync_host`、`@sync_host_history`、`@selected_managed_folder`、`@open_storage_path`。
- 序列化采用 `Json { ignoreUnknownKeys = true; coerceInputValues = true }` 容忍历史冗余字段或空值；编写 `LegacyStorageCompatTest` 对 v3.2.0 真实导出的 JSON/SQLite 样本做双向读写回归。

### 专项 3：三语国际化迁移（681 条 Key 零遗漏）

- 目前 `src/lang/` 下 `zh-cn.json`、`zh-tw.json`、`en-us.json` 各 **681 行**且由 CI 校验 Key 完全对齐。
- 编写一次性 Python/Kotlin 脚本将三份 JSON 转为标准 Android 资源：
  - `res/values/strings.xml`（英文兜底 `en-us`）
  - `res/values-zh-rCN/strings.xml`（简体中文）
  - `res/values-zh-rTW/strings.xml`（繁体中文）
- 自动把 `{var}` 占位符映射为 `%1$s` / `%1$d`，并转义单引号与 XML 特殊字符；应用内语言切换通过 `AppCompatDelegate.setApplicationLocales()` 即时生效，同时在 Gradle CI 中保留三语 XML Key 一致性校验。

### 专项 4：视觉保真（对齐 `DESIGN.md`）与 120Hz 流畅度专项

1. **1:1 落地 [DESIGN.md](file:///home/ubuntu/Xmusic/DESIGN.md)**：
   - 在 `ui/theme/` 忠实移植 6 套内置种子（`xmusic`/`ocean`/`iris`/`coral`/`amber`/`slate`）+ 自定义种子色 + 封面动态取色引擎，严格执行亮色 AA 对比度保护、暗色禁用 `#000000` 与 5 级 `SurfaceContainer` 阶差。
   - 在 `ui/components/m3e/` 原生实现带实时圆角形变与弹簧缩放的 `ExpressiveButton`、`ExpressiveIconButton`、`ExpressiveButtonGroup`、`ExpressiveSwitch`、`SegmentedCard`，全部直跑 Compose 原生渲染管线（不再有 JS 线程瓶颈）。
2. **发挥 Compose 独家体验上限**：
   - 使用 `SharedTransitionLayout` 实现迷你 `PlayerBar` / 歌单封面 → 全屏 `PlayDetail` / 歌单详情页丝滑共享元素过渡；
   - 接入 Android 14+ 原生预测性返回手势（Predictive Back）；
   - `FluidBgView`、`WavyProgressView`、`SpectrumView` 首期通过 `AndroidView` 复用，并绑定 Lifecycle / 弹窗暂停与滑动降频；二期视需求可进一步纯 Compose `Canvas`/`AGSL` 化。
3. **120Hz 硬保障**：
   - 所有列表 UI 数据类标注 `@Immutable`，`LazyColumn` 严格提供稳定 `key` 与 `contentType`；
   - 建立 `:baselineprofile` 基准配置文件 + R8 全量优化；
   - **一律以 Release（或 Benchmarkable）构建评估流畅度**，避免 Compose Debug 未优化导致的误判。

### 专项 5：CI 流水线与 `us-oracle-02` Redroid 自动化验收改造

- **GitHub Actions（`.github/workflows/`）**：移除 Node.js、`npm ci`、`eslint`、`tsc`、`BundleHermesCTask` 步骤，改为纯 Gradle 流水线（三语 XML Key 对拍 + `./gradlew testDebugUnitTest` + `./gradlew assembleRelease`）。
- **UI 自动化测试适配**：在 Compose 根部启用 `Modifier.semantics { testTagsAsResourceId = true }`，为关键Tab、按钮、搜索框、播控组件设置稳定的 `testTag`，使 `us-oracle-02` 的 `ui_test_runner.py` 可继续精准定位。
- **帧率量化验收**：在验收脚本新增 `adb shell dumpsys gfxinfo com.startips.xmusic framestats` 采集，在 Redroid 与实机同场景对比 **v3.2.0 vs v4.0** 的 `Janky frames %` 与 `95th/99th percentile` 帧耗时。

---

## 五、分阶段实施里程碑（M0 → M5）

| 阶段 | 核心目标与交付物 | 验收门禁（Done Definition） |
| :--- | :--- | :--- |
| **M0：工程骨架与原生底座解耦** | 创建 `compose-v4` 分支；搭好 Kotlin 2.1 + Compose + Material 3 工程；完成 B 类 10 个 Helper 剥离 React；移植 `DESIGN.md` 动态主题引擎与 M3E 基础组件；三语 `strings.xml` 转换脚本落盘 | `./gradlew assembleDebug` 与单元测试通过；可冷启进入空壳首页；支持 6 套种子色、明暗与中英繁实时切换 |
| **M1：纯 Kotlin 音源与播放内核闭环** | 重写 `wy`/`kw`/`tx`/`kg`/`mg` 5 大纯 Kotlin 音源 SDK；打通 `QuickJsEngine` 自定义源（`https://m-api.ceseet.me/script`）与自动换源；接通 Media3 播放、队列与 `XmusicStorageEngine` 兼容层 | 5 平台加密/解密/解析 JVM 单测全绿；`LegacyStorageCompatTest` 通过；可在命令行/测试页实播在线歌曲与切歌 |
| **M2：核心浏览与沉浸播控 MVP** | 实现竖屏 4-Tab（搜索/歌单/榜单/我的）+ 横屏 `Aside` 自适应壳；悬浮 `PlayerBar`；歌单详情 & 评论；全屏 `PlayDetail`（共享元素过渡、流光背景、波形进度条、逐字歌词） | 完成「搜索 → 播控 → 详情 → 切歌 → 歌词」主链路；Pixel 与国产机 120Hz 滑动/转场无明显掉帧 |
| **M3：个人曲库、本地音乐与微件** | 自建/收藏歌单增删改排序、多选批量操作；本地音乐扫描与标签编辑；文件下载与缓存管理；接通 4×1 / 4×2 桌面微件 | 多千首大歌单滚动与排序流畅；下载与本地扫描可用；桌面微件控制与切歌同步正常 |
| **M4：高阶功能全量对齐** | 全量设置页（分段卡片）；5 段参量均衡器 DSP 面板；本机听歌统计与金句海报分享；WebDAV 备份恢复 & LX 同步协议；桌面悬浮歌词 & 应用内更新 | 功能覆盖度 100% 对齐 v3.2.0；海报导出/分享、WebDAV 双向备份、DSP 音效与桌面歌词均通过实测 |
| **M5：性能压测、升级验收与上线** | 生成 `:baselineprofile`；R8 混淆规则精简；GitHub Actions 纯 Gradle CI 联调；v3.2.0 → v4.0 覆盖安装数据无损实测；`us-oracle-02` 中英双语多 DP 自动化测试 | Release 包体积与冷启显著优于 v3.2.0；`gfxinfo` 帧率达标；Redroid 全量用例中英双语通过；覆盖安装歌单/设置/自定义源 100% 保留 |

---

## 六、风险矩阵与回滚安全网

| 风险点 | 严重度 | 应对与兜底策略 |
| :--- | :--- | :--- |
| **个别音源（尤其酷狗 `infSign`/歌词解密）Kotlin 移植存在细微字节偏差** | 高 | 必须以「原 JS 函数输入→输出」建立黄金向量单测；遇顽固混淆算法可阶段性保留单文件跑在 QuickJS 中兜底，不阻塞 UI 里程碑 |
| **v3 老用户历史存储数据存在未预期缺省字段导致反序列化崩溃** | 高 | 全量模型启用宽松 JSON 解析（默认值 + 忽略未知键），失败单条降级跳过而不崩库；使用真实旧版 `xmusic_kv.db` 样本实测 |
| **在 Debug 包体验到 Compose 卡顿导致误判** | 中 | 严格以 `assembleRelease`（含 Baseline Profile + R8）+ `LayoutInspector` 重组计数与 `gfxinfo` 指标为准 |
| **国产机列表快滑叠加 AGSL 流光背景导致 GPU 过绘** | 中 | 列表页默认降低流光重绘帧率或仅在静止/详情页全功率运行，使用 `graphicsLayer` 隔离重绘层 |
| **开发周期跨度长导致中途功能遗漏** | 中 | 严格按 M0→M5 分阶段交付，每阶段跑通可执行 APK；`dev`/`master` 保持 v3 稳定可发版，随时可回退 |

---

## 七、开工前请确认的 3 个细节

审阅本方案后，请确认以下 3 点即可开始执行 **M0**：

1. **`compose-v4` 分支目录布局**：在 `compose-v4` 分支中，是否直接将 Android 工程提升到**仓库根目录**（推荐：Android Studio 开箱即用、CI 路径最干净），还是继续放在 `android/` 子目录下？
2. **M1 音源重写验收顺序**：建议先打通 **`wy`（网易云）+ `kw`（酷我）** 跑通核心搜索/榜单/歌词/在线播控全链路，再顺次补全 **`tx` + `kg` + `mg`**，是否认可？
3. **当前文档留档方式**：是否先把工作区新增的 [DESIGN.md](file:///home/ubuntu/Xmusic/DESIGN.md) 与本方案 [COMPOSE_V4_PLAN.md](file:///home/ubuntu/Xmusic/doc/COMPOSE_V4_PLAN.md) 先提交到 `dev` 分支留档，然后再从 `dev` 切出 `compose-v4` 正式开工？
