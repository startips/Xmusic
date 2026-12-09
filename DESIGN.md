# Xmusic UI 设计系统与视觉规范（DESIGN.md）

> 本文档是 **Xmusic** 的视觉语言与界面工程单一事实来源（Single Source of Truth），面向人类设计评审与 AI 编码代理。所有新增界面、组件重构与视觉微调均须对齐本规范。

---

## 1. 视觉定位与整体氛围（Visual Identity & Atmosphere）

- **技术基线**：Android-first 纯原生 **Kotlin + Jetpack Compose + Material 3 Expressive（Compose v4）** 架构，搭配自研单种子动态主题引擎（[XmusicTheme.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicTheme.kt)、[XmusicColorEngine.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicColorEngine.kt)）。
  - 动效基于 Compose Spring 动画（`XmusicMotion`）与原生自定义渲染视图（[FluidBackdrop.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/FluidBackdrop.kt)、[WavyProgressBar.kt](app/src/main/java/com/startips/xmusic/ui/components/player/WavyProgressBar.kt)、[SpectrumView.kt](app/src/main/java/com/startips/xmusic/ui/view/SpectrumView.kt)）。
- **整体调性**：**触感化（Tactile）、弹簧物理驱动（Spring-Driven）、色调分层（Tonal-Layered）、专辑封面联动（Cover-Reactive）** 的移动端音乐播放器体验。
  - **信息密度**：日常均衡密度（5/10）——列表清晰易扫视，弹窗/均衡器/统计面板结构克制。
  - **动态表达**：富有弹性的微交互（7/10）——按下形变圆角、连接式胶囊控件、弹性导航指示器与波形进度条。
- **双模式背景架构**（[XmusicApp.kt](app/src/main/java/com/startips/xmusic/ui/shell/XmusicApp.kt)、[FluidBackdrop.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/FluidBackdrop.kt)）：
  1. **动态流光模式（`settings.dynamicBg`）**：由原生 `FluidBgView` 渲染 4 光斑（4-orb）环境氛围背景，底色绑定 `MaterialTheme.colorScheme.background`：
     - 支持随专辑封面取色（`settings.dynamicCoverColor`），并在 `PlayDetailOverlay` 开启音乐频谱律动（`audioReactive = isPlaying && (visualizerMode == "bars" || visualizerMode == "ribbon")`）；
     - 具备遮挡自动暂停机制（`occluded` 参数），弹窗/全屏浮层遮挡时自动暂停底层流光渲染，避免冗余 GPU/CPU 消耗。
  2. **静态色调模式**：使用 `MaterialTheme.colorScheme.background` / `surface`，保持干净的低对比底衬。
- **M3E 冷启动开屏动画（Harmonic Morph）**（[XmusicSplashOverlay.kt](app/src/main/java/com/startips/xmusic/ui/splash/XmusicSplashOverlay.kt)、[SplashThemeStore.kt](app/src/main/java/com/startips/xmusic/ui/splash/SplashThemeStore.kt)）：
  - 基于冷启动主题快照（支持 6 套内置种子色、封面色与 Android 12+ 壁纸动态取色），以 0-GC 原生 Canvas 依次编排：色调环境晕染 + 抗色带抖动噪点 → 同心波浪声波环扩散 → 8 瓣 M3E 扇贝（Cookie/Scallop）容器弹簧过冲形变 → 三层 Xmusic 矢量徽标错峰入场与高光扫光 → 极简 `"Xmusic"` 品牌字标与三段式声波胶囊呼吸动画；完整尊重系统减弱动画设置。

---

## 2. 动态色彩体系（Material 3 Expressive Tonal Color System）

> 核心实现：[XmusicColorEngine.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicColorEngine.kt)、[XmusicThemeSeed.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicThemeSeed.kt)、[XmusicTheme.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicTheme.kt)。

Xmusic 采用 **单种子动态色阶引擎**（`XmusicColorEngine.buildPalette(seedColor, isDark)`）并兼容 **Android 12+ Material You 系统壁纸动态取色**（`themeSeedId = "dynamic"`，调用 `dynamicLightColorScheme` / `dynamicDarkColorScheme`）：整个应用的所有主色、容器色、中性背景阶梯、文字与描边均由当前 `MaterialTheme.colorScheme` 与 `LocalXmusicExtraColors` 提供，严禁在 UI 组件内硬编码静态十六进制颜色。

### 2.1 内置主题种子（`XMUSIC_THEME_SEEDS`）

| 主题 ID | 中文名称 | 种子色值 | 色相描述 | 适用气质 |
| :--- | :--- | :--- | :--- | :--- |
| `xmusic`（默认） | 翡翠绿（Emerald Mint） | `rgb(77, 175, 124)` (`#4DAF7C`) | 清新低刺眼的中高明度翠绿 | 默认品牌识别色，全天候耐看 |
| `ocean` | 海洋蓝（Ocean Blue） | `rgb(59, 130, 206)` (`#3B82CE`) | 澄澈冷调钴蓝 | 通透、冷静、理性 |
| `iris` | 鸢尾紫（Iris Violet） | `rgb(124, 92, 204)` (`#7C5CCC`) | 克制收敛的紫罗兰（非高饱和霓虹紫） | 夜间沉浸、氛围感 |
| `coral` | 珊瑚粉（Warm Coral） | `rgb(218, 92, 114)` (`#DA5C72`) | 温润玫红珊瑚 | 活力、人声/流行歌单 |
| `amber` | 琥珀金（Golden Amber） | `rgb(212, 132, 42)` (`#D4842A`) | 暖调焦糖琥珀 | 黑胶复古、温暖听感 |
| `slate` | 岩板灰（Cool Slate） | `rgb(92, 118, 130)` (`#5C7682`) | 低饱和青灰 | 极简、专注、专业工具感 |

同时支持 **Android 12+ 系统壁纸动态取色（`dynamic` / Monet）**、用户自定义种子色（`customSeedColor`）与封面动态取色（`dynamicCoverColor`）；设置页色卡采用 Pixel 风格 **三色分区色盘（Primary / PrimaryContainer / Tertiary）** 搭配选中态居中勾选徽章与弹簧缩放。

### 2.2 对比度与中性色校准规则

- **亮色模式对比度保护**：当种子色相对亮度 `> 0.175` 时，`buildM3ThemeColors()` 自动按比例向深炭色混合压暗 `m3-primary`，确保与 `#FFFFFF` 及亮色表面之间达到 `>= 4.5:1` WCAG AA 对比度。
- **暗色模式禁用纯黑（`#000000`）**：
  - 使用带 3% 种子色倾向的深炭灰作为基底：`m3-background`（基于 `rgb(12, 15, 13)` 混入 `3%` 种子色）、`m3-surface`（基于 `rgb(16, 18, 17)` 混入 `3%` 种子色）、`m3-surface-container-lowest`（`#0B0D0C`）；
  - 默认主文字 `m3-on-surface` 为 `#E2E3E1`、次级文字 `m3-on-surface-variant` 为 `#B3BCB7`，避免纯白 `#FFFFFF` 在深底上产生刺眼眩光。
- **5 级色调表面容器阶梯（Tonal Surface Hierarchy）**：通过渐进混入种子色区分层级，替代传统阴影和边框堆砌：

| Token | 亮色模式种子混入比例 | 暗色模式基底 & 混入比例 | 典型用途 |
| :--- | :--- | :--- | :--- |
| `m3-surface-container-lowest` | `#FFFFFF`（0%） | `#0B0D0C`（0%） | 最底层凹槽 / 纯净对比基底 |
| `m3-surface-container-low` | White + `4.5%` seed | `rgb(24, 26, 25)` + `5%` seed | `BottomNavBar`、低层级底栏 |
| `m3-surface-container` | White + `7.5%` seed | `rgb(30, 33, 31)` + `7%` seed | `SegmentedCardItem`、普通图标按钮底色 |
| `m3-surface-container-high` | White + `11.5%` seed | `rgb(38, 42, 40)` + `9%` seed | 悬浮 `PlayerBar`、`Dialog`、`ExpressiveButtonGroup` 轨道、`Input` |
| `m3-surface-container-highest` | White + `15.5%` seed | `rgb(47, 52, 49)` + `11%` seed | `ExpressiveButton(surface)`、关闭按钮底色、未开启 `ExpressiveSwitch` 轨道 |

### 2.3 语义色角色参考表

| 语义分组 | 核心 Tokens | 功能职责 |
| :--- | :--- | :--- |
| **Primary** | `m3-primary` / `m3-on-primary` / `m3-primary-container` / `m3-on-primary-container` | 主操作按钮（`filled`/`tonal`）、播放主按钮、榜单 Top 3 序号、列表选中态背景 |
| **Secondary** | `m3-secondary` / `m3-on-secondary` / `m3-secondary-container` / `m3-on-secondary-container` | 切歌翼型按钮、`BottomNavBar` 激活胶囊、次级强调容器 |
| **Tertiary** | `m3-tertiary` / `m3-on-tertiary` / `m3-tertiary-container` / `m3-on-tertiary-container` | 补色点缀（色相偏移 `+58°`）、`c-badge-secondary`（无损/24bit 徽章） |
| **Error** | `m3-error` / `m3-on-error` / `m3-error-container` / `m3-on-error-container` | 错误提示与破坏性操作反馈（亮 `#B3261E` / 暗 `#F2B8B5`） |
| **Neutral & Edge** | `m3-on-surface` / `m3-on-surface-variant` / `m3-outline` / `m3-outline-variant` / `m3-scrim` | 正文与辅助文本、分隔细线、弹窗半透明遮罩（亮 `0.36` / 暗 `0.52`） |
| **Inverse** | `m3-inverse-surface` / `m3-inverse-on-surface` / `m3-inverse-primary` | 反转提示气泡（Toast / Snackbar）与反色强调 |

### 2.4 徽章、状态点与旧版 Token 迁移策略

- **音质徽章（[TrackListItem.kt](app/src/main/java/com/startips/xmusic/ui/components/list/TrackListItem.kt) `QualityTagBadge`）**：
  - `SECONDARY`（无损 / 24bit FLAC）→ `LocalXmusicExtraColors.current.badgeSecondary`（映射 `tertiary`）
  - `TERTIARY`（320k 高品质）→ `LocalXmusicExtraColors.current.badgeTertiary`（映射 `secondary`）
  - 徽章底色使用 `textColor.copy(alpha = if (isDark) 0.20f else 0.14f)`，克制通透。
- **更新提醒红点**：[XmusicApp.kt](app/src/main/java/com/startips/xmusic/ui/shell/XmusicApp.kt) `HomeTopBar` 设置按钮通过 M3 `BadgedBox` + `Badge` 挂载 `LocalXmusicExtraColors.current.updateDot`（`#E53935` 亮 / `#FF453A` 暗）。
- **Token 铁律**：**所有新建或重构组件必须直接使用 `MaterialTheme.colorScheme` 语义色与 `LocalXmusicExtraColors`**。

---

## 3. 排版、字重与多 DP 字体缩放规范（Typography, Weight & Adaptive DP Scaling）

> 核心实现：[XmusicTheme.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicTheme.kt)（`XmusicTypography`、`XmusicSecondaryWeight`、`computeAdaptiveFontBoost`）。

本规范针对中文（CJK）界面与主流国产旗舰可变字体（如小米 HyperOS `MiSans`）以及标准 `Noto Sans CJK` 完成了多机型实机校准，旨在消除“发虚偏细”与“大字裁切”两个极端。

### 3.1 排版基底与字重校准原则

1. **统一排版基线**：所有 `XmusicTypography` 角色强制开启 `PlatformTextStyle(includeFontPadding = false)`、`LineHeightStyle(Alignment.Center, Trim.None)` 与 `letterSpacing = 0.sp`，保证中英文混排垂直居中对齐、避免紧缩字距与顶底裁切。
2. **字重分层校准（针对 `MiSans` 等细骨可变字体）**：
   - **禁止使用 `FontWeight.Normal (400)` 作为常规界面中文文案字重**（在 HyperOS `MiSans` 可变字体下 `400` 光学明显偏细发虚）；
   - **`XmusicSecondaryWeight = FontWeight(450)`**：用于次级元信息（歌手名、歌曲时长、设置副说明、次行歌词），视觉比 `400` 更清晰扎实，同时与 `500 Medium` 主标题保持清晰层级；
   - **`FontWeight.Medium (500)`**：用于主列表歌名、歌单卡片标题、芯片标签、输入框、设置开关项、次级按钮；
   - **`FontWeight.SemiBold (600)`**：用于选中/激活态（当前播放歌名、选中芯片/底栏/分段项）、设置卡片组标题、`Filled` 主按钮、音质/音源徽章；
   - **`FontWeight.Bold (700)`**：用于页面顶栏大标题、弹窗/抽屉标题、播放页主歌名、全屏活跃歌词行。
3. **温和的 `smallestScreenWidthDp` 线性自适应缩放（`computeAdaptiveFontBoost`）**：
   - 仅依据屏幕短边 `smallestScreenWidthDp`（横屏不误放大）进行平滑补偿，避免阶梯突变或与系统大字体叠加撑破布局：
     - 当系统 `fontScale > 1.15f` 或 `smallestWidthDp <= 380`（如 `360dp` 小屏）：缩放倍率固定 **`1.00×`**；
     - 当 `380dp < smallestWidthDp < 430dp`：线性平滑递增 `1.0f + ((smallestWidthDp - 380f) / 50f) * 0.05f`（例如 `393dp` → `1.013×`，小米 14 Ultra `411dp` → **`1.031×`**）；
     - 当 `smallestWidthDp >= 430dp`：封顶 **`1.05×`**。
   - 在 `XmusicTheme` 根部通过 `LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * boost)` 统一注入，**禁止在子页面二次叠乘 `fontScale`**。

### 3.2 `XmusicTypography` 全局字号阶梯

| Material 3 Role | 字号（`sp`） | 字重（`FontWeight`） | 行高（`sp`） | 典型用途 |
| :--- | :--- | :--- | :--- | :--- |
| `headlineMedium` | `23.sp` | `Bold (700)` | `29.sp` | 首页顶栏页面大标题（`HomeTopBar`） |
| `headlineSmall` | `20.sp` | `Bold (700)` | `26.sp` | 大区块主标题 |
| `titleLarge` | `18.5.sp` | `Bold (700)` | `25.sp` | 弹窗 / 底部抽屉标题（设置、队列、播放设置） |
| `titleMedium` | `16.sp` | `Medium (500)` | `22.sp` | 歌曲列表主标题、曲库分组标题 |
| `titleSmall` | `15.sp` | `SemiBold (600)` | `20.sp` | 设置卡片组标题、面板小节标题 |
| `bodyLarge` | `15.5.sp` | `Medium (500)` | `21.sp` | 默认正文、设置开关项与操作行 |
| `bodyMedium` | `14.sp` | `Medium (500)` | `19.5.sp` | 歌单卡片双行标题、次级正文 |
| `bodySmall` | `13.sp` | `XmusicSecondaryWeight (450)` | `18.sp` | 歌手名、设置辅助说明、常规元信息 |
| `labelLarge` | `14.sp` | `Medium (500)` | `19.sp` | 音源/分类/歌单芯片、`Md` 按钮 |
| `labelMedium` | `12.5.sp` | `Medium (500)` | `16.sp` | 底部导航标签、`Sm` 按钮、时长/时间戳 |
| `labelSmall` | `10.5.sp` | `SemiBold (600)` | `14.sp` | 音质徽章（`HR`/`SQ`/`HQ`）、音源微徽章 |

### 3.3 核心组件与页面字体映射基准

> 以下参数均在 `compact_360dp`（`360×800dp`）、`xiaomi14u_2k`（`411×914dp`）与 `landscape_851dp` 三档分辨率实机验收通过（0 裁切、0 告警）。

| 组件 / 页面 | 元素 | 字号 / 行高 | 字重 | 布局防裁切约束 |
| :--- | :--- | :--- | :--- | :--- |
| `HomeTopBar` | 页面大标题 | `23.sp` | `Bold` | `maxLines = 1`，`Ellipsis` |
| `TrackListItem` | 歌名 / 歌手 / 时长 / 序号 | `16.sp` / `13.sp` / `12.5.sp` / `13.5.sp` | `Medium`(播中`SemiBold`) / `W450` / `W450` / `Medium`(Top3`SemiBold`) | 行容器 `defaultMinSize(minHeight = 58.dp)` |
| `SongListScreen` / `SearchScreen` | 歌单网格卡片标题 / 播放量 | `14.sp` (`lineHeight = 19.5.sp`) / `11.sp` | `Medium` / `SemiBold` | `maxLines = 2`，**严禁写死标题容器高度**，卡片底部留 `padding(bottom = 4.dp)` |
| `SourceSelectorRow` / `TagChip` / `PlaylistTabChip` | 音源与分类胶囊 | `14.sp`（音源）/ `13.5.sp`（标签） | 未选 `Medium` / 选中 `SemiBold` | `maxLines = 1`，`softWrap = false` |
| `SearchScreen` | 搜索输入 / 占位 / 切换胶囊 | `15.sp` / `15.sp` / `13.5.sp` | `Medium` / `W450` / `SemiBold` | `singleLine = true` |
| `FloatingPlayerBar` | 歌名 / 歌手或实时歌词 | `15.5.sp` / `13.sp` | `SemiBold` / `W450` | `maxLines = 1`，`Ellipsis` |
| `BottomNavBar` / `NavigationRail` | 导航标签 | `12.sp` | 未选 `Medium` / 选中 `SemiBold` | `maxLines = 1`，`Ellipsis` |
| `SettingsSheetContent` | 顶栏 / 组标题 / 开关行 / 副说明 / 色卡名 | `19.sp` / `15.5.sp` / `15.sp` / `12.5.sp` / `12.sp` | `Bold` / `SemiBold` / `Medium` / `W450` / `Medium`(选中`SemiBold`) | 所有标题行 `maxLines = 1` + `weight(1f)` |
| `PlayDetailOverlay` | 歌名 / 歌手 / MiniLyric / 音质徽章 / 时间戳 | `18.sp` / `14.sp` / `16.sp & 13.5.sp` / `11.5.sp` / `12.5.sp` | `Bold` / `Medium` / `Medium & W450` / `SemiBold` / `Medium` | 时间戳启用 `tnum` |
| `SyncedLyricList` | 活跃歌词 / 非活跃歌词 / 翻译 / 罗马音 | `21.sp(29)` / `16.sp(23)` / `14.5 & 13.sp` / `13 & 12.sp` | `Bold` / `Medium` / `W450` / `W450` | 居中换行，留足行间距 |
| `ExpressiveButton` / `ExpressiveButtonGroup` | `Sm` / `Md` / `Lg` 文案 | `13.sp` / `14.sp` / `15.sp` | `Filled` 或激活态 `SemiBold`，其余 `Medium` | `Sm 32dp` / `Md 38dp` / `Lg 44dp` |
| `QualityTagBadge` / `SourceTagBadge` | 音质与音源微徽章 | `10.5.sp` | `SemiBold` | `maxLines = 1`，`softWrap = false` |

### 3.4 中英双语（`zh_cn` / `en_us`）与数字排版规则

1. **英文溢出防御**：英文文案通常比简体中文长 `30%–60%`。所有单行标题、按钮、分段选项与底部 Tab 标签**必须**显式声明 `maxLines = 1` 与 `overflow = TextOverflow.Ellipsis`（胶囊徽章加 `softWrap = false`），且父容器合理分配 `Modifier.weight(1f)`，防止换行撑破顶栏或按钮高度。
2. **动态数字防抖**：播放时长、总时长、榜单序号、听歌统计、均衡器频段 dB 值等实时跳变或对齐数字，统一使用 `LocalTextStyle.current.copy(fontFeatureSettings = "tnum")`（见 `TrackListItem.kt`、`PlayDetailOverlay.kt`、`EqualizerSheet.kt`、`ListeningStatsSheet.kt`）。

---

## 4. 形状、间距与层级（Shape, 4dp Spacing & Tonal Elevation）

### 4.1 间距网格（`M3Spacing`，4dp 基准）

| Token | 数值（dp） | 常见用途 |
| :--- | :--- | :--- |
| `xxs` | `4` | 紧凑图标与文字微距、分组外边距微调 |
| `xs` | `8` | 控件组内间距、顶栏按钮间距、悬浮底栏间距 |
| `sm` | `12` | 按钮水平内边距、紧凑卡片内边距 |
| `md` | `16` | 标准页面左右留白、常规卡片/列表内边距 |
| `lg` | `20` | 弹窗头部边距、大块区块间隔 |
| `xl` | `24` | 主页面大区块呼吸留白 |
| `xxl` | `32` | 空状态/视觉中心留白 |

### 4.2 圆角与描边阶梯（`M3Radius` & `M3BorderWidths`）

- **`M3Radius`**：`normal: 4` · `xs: 8` · `sm: 12` · `md: 16` · `lg: 20` · `xl: 28` · `full: 9999`
- **`M3BorderWidths`**：`normal: 0.4` · `normal1: 0.6` · `normal2: 1` · `normal3: 1.4` · `normal4: 2`

### 4.3 标志性 M3E 非对称与连接几何（Signature Expressive Geometry）

1. **分段卡片组（[SegmentedCard.tsx](src/components/common/m3e/SegmentedCard.tsx)）**：
   - `SegmentedCardGroup` 使用 `gap: 2`，内部 `SegmentedCardItem` 采用 `20dp` 外角 + `6dp` 内接缝，底色 `m3-surface-container`，形成类似设置项分组的柔和“抱团”视觉。
2. **连接式胶囊按钮组（[ExpressiveButtonGroup.tsx](src/components/common/m3e/ExpressiveButtonGroup.tsx)）**：
   - 外轨道 `borderRadius: 20`、`padding: 3`、`gap: 3`；选中项圆角变形至 `16–18dp` 且弹性伸展（`flex: 1 → 1.14`，按下 `1.2`），未选中项保持 `6dp` 内接缝。
3. **播放详情页翼型控制键（[ControlBtn.tsx](src/screens/PlayDetail/Vertical/Player/components/ControlBtn.tsx) & [SpringControlButton.tsx](src/components/player/SpringControlButton.tsx)）**：
   - 上一曲/下一曲采用不对称圆角：外侧 `M3Radius.full`，靠向播放键的一侧为 `18dp`，按下时向 `14dp` 柔化形变；
   - 主播放/暂停键在「胶囊（`M3Radius.full`）」与「圆角方（`playRadius: 22`）」之间平滑形变。
4. **圆形→方圆图标按钮（`ExpressiveIconButton`）**：
   - 静息态为正圆（`size / 2`），按下或激活态形变为 Squircle 方圆（`max(8, round(size * 0.36))`）。

### 4.4 色调层级与 Elevation 纪律

- 页面主体信息优先通过 **`m3-surface-container-*` 色调阶差** 区分层级，避免在常规列表外再套边框卡片和投影。
- Android `elevation` 仅保留给真正的悬浮/覆盖层：
  - 悬浮 `PlayerBar`：`elevation: 4`，`borderRadius: 22`，`m3-surface-container-high`；
  - 居中模态 `Dialog`：`elevation: 6`，`borderRadius: M3Radius.xl (28)`，`m3-surface-container-high`；
  - 侧滑二级页（如 `Setting`）：`elevation: 16`；
  - 底部抽屉 `Popup`：`elevation: 0`，依靠 `m3-scrim` 遮罩、大圆角及顶部 `36 × 4` 拖拽胶囊区分层深。

---

## 5. 动效与触感反馈（Spring Motion & Haptics）

### 5.1 `M3Motion` 弹簧参数表（[m3.ts](src/theme/m3.ts)）

| 预设名 | `damping` | `stiffness` | `mass` | `useNativeDriver` | 适用场景 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `spatialFast` | `18` | `280` | `0.85` | `true` | 快速空间位移/面板切换 |
| `spatialDefault` | `20` | `210` | `1` | `true` | 标准空间位移 |
| `expressiveBounce` | `13` | `320` | `0.78` | `true` | 按钮/图标松手回弹 |
| `shapeMorph` | `17` | `290` | `0.8` | `false` | 圆角半径、胶囊尺寸、开关滑块形变 |
| `pressSpring` | `14` | `340` | `0.72` | `true` | 按下瞬时缩放反馈 |
| `effectsFast` | — | — | `180ms` | `true` | 纯透明/色彩类轻量过渡 |

- **顶栏切换动效**（[Header.tsx](src/screens/Home/Vertical/Header.tsx)）：Tab 切换时标题与右侧配件伴随方向性位移（`±14dp translateX`，`220ms`，`Easing.bezier(0.05, 0.7, 0.1, 1.0)`）与 `170ms` 淡入。
- **底部导航联动形变**（[BottomNavBar.tsx](src/screens/Home/Vertical/BottomNavBar.tsx)）：横向滑页驱动指示胶囊 `homePillStretch` 弹性拉伸（`scaleX: 1 → 1.22`，`scaleY: 1 → 0.88`）。
- **原生波形进度条**（[WavyProgressBar.tsx](src/components/player/WavyProgressBar.tsx)）：`XmusicWavyProgressView` 默认振幅 `2.3`、波长 `34`、线宽 `3.4`、指示条 `4.5 × 17`，支持 `'off' | 'bars' | 'ribbon'` 三种频谱可视化模式。

### 5.2 触感反馈分级（[haptics.ts](src/utils/haptics.ts)）

所有触感由 `common.enableHaptics` 开关统一控制，按交互权重分级调用：
- `hapticTick()`：底部导航切换、`ExpressiveSwitch`、`ExpressiveButtonGroup` 选项切换；
- `hapticLight()`：`ExpressiveButton`、`ExpressiveIconButton`、播控按钮常规点击；
- `hapticConfirm()`：长按操作（`onLongPress`）；
- `hapticHeart()`：收藏/红心操作；
- `hapticHeavy()`：高权重确认动作。

---

## 6. 核心组件与页面范式（Component & Screen Blueprints）

1. **M3E 基础组件库**（`app/src/main/java/com/startips/xmusic/ui/components/m3e/`）：
   - `ExpressiveButton`：5 种变体 `Filled`（`primary`）、`Tonal`（`primaryContainer`）、`Secondary`（`secondaryContainer`）、`Surface`（`surfaceContainerHighest`）、`Destructive`（`error`）；3 档尺寸 `Sm`（`32dp`）/ `Md`（`38dp`）/ `Lg`（`44dp`）。
   - `ExpressiveIconButton`：默认 `40dp`（顶栏 `40dp`，弹窗关闭键 `36dp`，列表行 `34dp`），静息圆形 ↔ 按压/激活方圆形变，自动保证 `>= 44dp` 触控热区。
   - `ExpressiveSwitch`：`48 × 28` 跑道胶囊，按压态滑块膨胀形变，激活态内置对勾。
   - `ExpressiveChip`：未选全圆角胶囊 ↔ 选中 `10dp` 方圆形变 + 弹簧按压缩放 + 可选勾选图标，统一用于音源栏、分类/榜单标签、搜索模式/热词/历史与定时预设。
   - `ExpressiveButtonGroup` & `SegmentedCardGroup` / `SegmentedCardItem`：用于排序/音质/主题切换与分组设置卡片。
   - `XmusicLoadingIndicator` / `XmusicWavyLinearProgress` / `XmusicPullToRefreshBox`：多边形形变加载指示器（四叶草 ↔ 八瓣扇贝 ↔ 六芒柔星）、波浪进度条与 M3E 下拉刷新容器。
   - `XmusicDialog` / `XmusicBottomSheet` / `XmusicSheetHeader` / `XmusicSnackbarHost` / `XmusicFloatingToolbar`：统一 28dp 模态对话框、防回弹嵌套滚动抽屉、标准化抽屉顶栏、全局主题色 Snackbar 提示条与曲库多选悬浮胶囊工具栏。
2. **主界面框架（Home Shell）**（[XmusicApp.kt](app/src/main/java/com/startips/xmusic/ui/shell/XmusicApp.kt)）：
   - **顶栏（`HomeTopBar`）**：高 `52dp + statusBars`，左侧方向性切换页面大标题，右侧设置 `ExpressiveIconButton` + `BadgedBox` 更新红点。
   - **悬浮 `FloatingPlayerBar`**：`horizontal = 10dp`，`RoundedCornerShape(22dp)`，`surfaceContainerHighest`，集成 `MiniWavyProgressBar`。
   - **4-Tab 导航**：竖屏 `BottomNavBar` + 横屏 `NavigationRail`，统一采用 **未选 `Outlined` / 选中 `Rounded` 双态图标** + 选中弹性微弹与滑动 `secondaryContainer` 指示胶囊。
3. **音乐列表行**（[TrackListItem.kt](app/src/main/java/com/startips/xmusic/ui/components/list/TrackListItem.kt)）：
   - 最小行高 `58dp`；扁平无框分隔，选中播放态 `primaryContainer` 高亮，收藏键采用 `ExpressiveIconButton` 形变反馈，音质/音源复用 `QualityTagBadge` / `SourceTagBadge`。
4. **沉浸播放详情页**（[PlayDetailOverlay.kt](app/src/main/java/com/startips/xmusic/ui/screen/detail/PlayDetailOverlay.kt)）：
   - 集成 `FluidBackdrop`、原生 `WavyProgressBar`、连接翼型播控键与歌词/封面联动过渡。

---

## 7. 响应式多 DP、安全区与触控规范（Responsive, Safe Area & Touch）

- **横屏/平板断点**（[tools.ts](src/utils/tools.ts)）：
  - `isHorizontalMode(width, height)`：`width >= 600 && width / height > 1.15`；
  - 满足条件时首页切换至 `Horizontal` 侧边栏布局（`Aside` + `Main`），列表可通过 `getRowInfo()` 切换为双列网格（`50%` 宽度，`medium` 模式额外要求宽高比 `>= 1.8`）。
- **安全区与状态栏测量**（[SizeView.tsx](src/components/SizeView.tsx)、[PageContent.tsx](src/components/PageContent.tsx)）：
  - 始终通过 `useStatusbarHeight()`、`useNavigationBarHeight()`、`useSafeAreaInsets()` 读取原生实时 insets，**严禁硬编码状态栏或手势导航条高度**；
  - `SizeView` 在键盘弹出期间会自动跳过高度重设，禁止私自覆盖 `windowSizeTools` 窗口尺寸。
- **多 DP 验收矩阵与触控热区**：
  - 常规手机竖屏（小屏 `~360dp`、主流 `392–412dp`、大屏 `448dp+`）及宽屏横屏（`>= 600dp`）均须保证无横向溢出、无文字截断失效、无底部操作被导航条遮挡；
  - 交互元素（含小型图标/清除键）通过自身尺寸或 `hitSlop` 保证等效触控热区尽量达到 **`>= 44dp`**（至少不少于 `36dp + hitSlop` 扩区）。

---

## 8. 反“AI 廉价模板味”与工程红线（Anti-Slop & Do-Not-Do Guardrails）

| 禁止项（DO NOT） | 正确做法（DO） |
| :--- | :--- |
| 在组件 `StyleSheet` 中硬编码 `#xxx` / `rgba(...)` 颜色 | 全部从 `useTheme()` 读取 `m3-*` 角色，透明变体用 `withAlpha()` |
| 使用纯黑 `#000000` 或高饱和 AI 霓虹紫/青外发光渐变 | 暗色用带种子倾向的深炭色阶梯；强调色严格受单种子系统约束 |
| 在新建或重构代码里继续新增 `c-*` 旧版兼容 Token | 新代码一律使用 `m3-*`（如 `m3-surface-container-high`、`m3-on-surface`） |
| 无意义地“卡片套卡片”、四处堆砌 `elevation` 阴影或粗边框 | 用 `m3-surface-container-*` 色调阶差与留白/分组卡片区分层级 |
| 直接使用 `FontWeight.Normal (400)` 写中文主/副文案导致 `MiSans` 发虚偏细 | 副文案统一用 `XmusicSecondaryWeight (450)`，主文案/标签/开关项用 `Medium (500)`，激活态/分组标题用 `SemiBold (600)` |
| 给歌单双行标题套固定高度容器或在子页面二次叠乘 `fontScale` | 歌单卡片标题采用 `14.sp Medium` / `lineHeight = 19.5.sp` / `maxLines = 2` 且不写死高度；DP 缩放仅由 `XmusicTheme` 的 `computeAdaptiveFontBoost` 统一注入 |
| 按钮/标题/Tab 不加 `maxLines = 1` 导致英文折行撑高 | 关键单行文本必须设 `maxLines = 1` + `TextOverflow.Ellipsis` + `Modifier.weight(1f)` |
| 引入 `vw`/`vh`、`box-shadow`、`:hover` 或未安装的库（`reanimated` / `NativeWind`） | 使用 RN Flexbox、`Platform` 样式与 `Animated` + `M3Motion` |
| 后台或被弹窗遮挡时继续跑高频全屏动画 | 使用页面焦点/栈顶状态与 `acquireFluidPause()` 暂停底层动画，防软件渲染 CPU 打满 |
| 用单调居中大转圈应付加载或空白状态 | 提供贴合布局的骨架/占位提示与清晰可操作的空状态/错误恢复入口 |

---

## 9. UI 改版与验收闭环（Design-to-Code Workflow）

每次在 Xmusic 中新增页面或调整 UI 样式时，按以下 4 步执行闭环：

1. **对齐规范**：动手前先对照本 `DESIGN.md` 确认色彩角色、表面容器层级、圆角/间距与 M3E 组件选型。
2. **按规范编码**：优先复用 `ui/components/m3e/*`（`ExpressiveButton`、`ExpressiveChip`、`XmusicDialog`、`XmusicBottomSheet`、`XmusicSheetHeader`、`XmusicLoadingIndicator`、`XmusicSnackbarHost`、`XmusicFloatingToolbar`）与 `XmusicMotion` / `XmusicSpacing` / `XmusicRadius`，保持中英双语 i18n 文案与安全区适配完整。
3. **单元测试与编译检查**：修改后运行 `./gradlew testDebugUnitTest`（覆盖 `adaptiveFontBoostCurveRespectsDpAndAccessibilityScale` 等主题/排版单测）并验证 Release 编译通过。
4. **双语多 DP 实机/远程验收**：按 [TEST_CASES_V4.md](tools/ui-test/TEST_CASES_V4.md) 流程在远程 Redroid Android 15 环境完成 `compact_360dp`、`xiaomi14u_2k`、`landscape_851dp` 多 DP 与 **简体中文（`zh_cn`）** / **英文（`en_us`）** 双语截图检查，确认 0 文本裁切、0 重叠告警后再清理进程。

> **维护约定**：当 `ui/theme/*`、`ui/components/m3e/*` 或核心导航/播控结构发生设计系统级变更时，须同步更新本 `DESIGN.md`。
