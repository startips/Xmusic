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

### 4.1 间距网格（`XmusicSpacing`，4dp 基准）

> 定义位置：[XmusicDesignTokens.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicDesignTokens.kt)

| Token | 数值（dp） | 常见用途 |
| :--- | :--- | :--- |
| `xxs` | `4.dp` | 紧凑图标与文字微距、分组外边距微调 |
| `xs` | `8.dp` | 控件组内间距、顶栏按钮间距、悬浮底栏间距 |
| `sm` | `12.dp` | 按钮水平内边距、紧凑卡片内边距 |
| `md` | `16.dp` | 标准页面左右留白、常规卡片/列表内边距 |
| `lg` | `20.dp` | 弹窗头部边距、大块区块间隔 |
| `xl` | `24.dp` | 主页面大区块呼吸留白 |
| `xxl` | `32.dp` | 空状态/视觉中心留白 |

### 4.2 圆角阶梯（`XmusicRadius`）

- **`XmusicRadius`**：`normal: 4.dp` · `xs: 8.dp` · `sm: 12.dp` · `md: 16.dp` · `lg: 20.dp` · `xl: 28.dp` · `full: 9999.dp`

### 4.3 标志性 M3E 非对称与连接几何（Signature Expressive Geometry）

1. **分段卡片组（[SegmentedCard.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/SegmentedCard.kt)）**：
   - `SegmentedCardGroup` 使用 `2.dp` 内缝，内部 `SegmentedCardItem` 采用 `20.dp` 外角 + `6.dp` 内接缝，底色 `surfaceContainer`，形成类似设置项分组的柔和“抱团”视觉。
2. **连接式胶囊按钮组（[ExpressiveButtonGroup.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/ExpressiveButtonGroup.kt)）**：
   - 外轨道 `20.dp` 圆角、`3.dp` 内边距与项间距；选中项圆角变形至 `16–18.dp` 并伴随弹性伸展，未选中项保持 `6.dp` 内接缝。
3. **播放详情页翼型控制键（[PlayDetailOverlay.kt](app/src/main/java/com/startips/xmusic/ui/screen/detail/PlayDetailOverlay.kt)）**：
   - 上一曲/下一曲采用不对称圆角：外侧 `XmusicRadius.full`，靠向播放键的一侧为 `18.dp`，按下时向 `14.dp` 柔化形变；
   - 主播放/暂停键在「胶囊（`XmusicRadius.full`）」与「圆角方（`22.dp`）」之间平滑形变。
4. **圆形→方圆图标按钮（[ExpressiveButton.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/ExpressiveButton.kt) `ExpressiveIconButton`）**：
   - 静息态为正圆（`size / 2`），按下或激活态形变为 Squircle 方圆（`max(8.dp, size * 0.36f)`）。

### 4.4 色调层级与 Elevation 纪律

- 页面主体信息优先通过 **`surfaceContainer*` 色调阶差** 区分层级，避免在常规列表外再套边框卡片和投影。
- `shadowElevation` / `tonalElevation` 仅保留给真正的悬浮/覆盖层：
  - 悬浮 `FloatingPlayerBar`：`RoundedCornerShape(22.dp)`，`surfaceContainerHighest`；
  - 居中模态 `XmusicDialog`：`XmusicRadius.xl (28.dp)`，`surfaceContainerHigh`；
  - 底部抽屉 `XmusicBottomSheet`：依靠 `LocalXmusicExtraColors.current.scrim` 遮罩、大圆角及顶部拖拽指示条区分层深。

---

## 5. 动效与触感反馈（Spring Motion & Haptics）

### 5.1 `XmusicMotion` 弹簧参数表（[XmusicDesignTokens.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicDesignTokens.kt)）

| 预设名 | `dampingRatio` | `stiffness` | 适用场景 |
| :--- | :---: | :---: | :--- |
| `spatialFast()` | `0.58f` | `329f` | 快速空间位移/面板切换 |
| `spatialDefault()` | `0.69f` | `210f` | 标准空间位移 |
| `spatialSmooth()` | `0.78f` | `360f` | 平滑阻尼过渡 |
| `expressiveBounce()` | `0.42f` | `410f` | 按钮/图标松手回弹 |
| `shapeMorph()` | `0.56f` | `362f` | 圆角半径、胶囊尺寸、开关滑块形变 |
| `pressSpring()` | `0.45f` | `472f` | 按下瞬时缩放反馈 |
| `jellyLead()` / `jellyTrail()` / `jellySettle()` | `0.54f` / `0.62f` / `0.50f` | `540f` / `320f` / `430f` | 导航指示胶囊果冻拉伸与落位（[JellyIndicator.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/JellyIndicator.kt)） |
| `dialogPop()` | `0.64f` | `480f` | 对话框弹出入场 |
| `lyricFocus()` | `0.80f` | `170f` | 歌词当前行聚焦缩放与居中滑动 |

- **弹窗打开延迟**：打开弹窗类入口统一使用 `XmusicMotion.SHEET_OPEN_DELAY_MS`（`40ms`），回弹与弹窗升起同时播放；仅切页类入口保留 `140~175ms`。
- **播放/暂停光晕**（[PlayPauseGlow.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/PlayPauseGlow.kt)）：播放 `1450ms` / 暂停 `950ms`（强度 `0.62`），深色峰值 `0.30`、浅色 `0.22`；由“中心填充 + 柔和外扩环”组成，扩散过半时环亮度须仍保持 `60%` 以上。Android 13+ 使用带抖动的 AGSL，低版本回退多段径向渐变。
- **播放器展开/收起**（[PlayerMorph.kt](app/src/main/java/com/startips/xmusic/ui/screen/detail/PlayerMorph.kt)）：播放条容器与封面共用一个进度（`0` 播放条 → `1` 详情页），只在布局/绘制阶段读取；飞行封面按落点尺寸排版、仅做变换，保证与真实封面无缝交接。省电模式退化为淡入淡出。
- **切歌换色**：仅播放键与进度条用 `XmusicMotion.TRACK_COLOR_MS`（`520ms`）在绘制阶段过渡，严禁逐帧动画整套 `colorScheme`（会触发全局重组）。

- **顶栏切换动效**（[XmusicApp.kt](app/src/main/java/com/startips/xmusic/ui/shell/XmusicApp.kt) `HomeTopBar` & `HomeHeaderMetrics`）：Tab 切换时标题与内容区伴随方向性平滑位移（`TAB_ENTER_MS = 260ms` / `TAB_EXIT_MS = 180ms`）与淡入淡出。
- **底部导航 / 侧边栏联动形变**（[XmusicApp.kt](app/src/main/java/com/startips/xmusic/ui/shell/XmusicApp.kt) + [JellyIndicator.kt](app/src/main/java/com/startips/xmusic/ui/components/m3e/JellyIndicator.kt)）：
  - 内部胶囊指示器由 `rememberJellySpan` 驱动头尾异步刚度果冻拉伸；
  - 外层悬浮胶囊本体由 `rememberNavDockScale` 驱动原位轻微缩放（见 5.3 第 6 条），不做位移，减弱动画模式下自动静默。
- **原生波形进度条**（[WavyProgressBar.kt](app/src/main/java/com/startips/xmusic/ui/components/player/WavyProgressBar.kt) + [WavyProgressView.kt](app/src/main/java/com/startips/xmusic/ui/view/WavyProgressView.kt)）：支持 `'off' | 'bars' | 'ribbon'` 三种频谱可视化模式。

### 5.2 触感反馈分级（[SystemUiHelper.kt](app/src/main/java/com/startips/xmusic/core/util/SystemUiHelper.kt) & `LocalXmusicHaptics`）

所有触感通过 `LocalXmusicHaptics.current.perform(HapticType.*)` 统一派发并受 `common.enableHaptics` 开关控制：
- `HapticType.TICK`：底部导航切换、`ExpressiveSwitch`、`ExpressiveButtonGroup` 选项切换；
- `HapticType.SCRUB_TICK`：进度条/均衡器精细拖动刻度反馈；
- `HapticType.LIGHT`：`ExpressiveButton`、`ExpressiveIconButton`、播控按钮、歌曲行与歌单卡片常规点击；
- `HapticType.CONFIRM`：长按操作与确认类反馈；
- `HapticType.HEART`：收藏/红心操作；
- `HapticType.HEAVY`：高权重破坏性或强确认动作。

### 5.3 动效与渲染工程踩坑清单（Motion & Rendering Pitfalls）

以下均为真机实测暴露出的典型坑点，后续改动列表、卡片、拖拽与主题联动时必须严格遵守：

1. **严禁对 `Color.Transparent`（`#00000000`）做 `animateColorAsState` 插值（会导致退高亮“灰黑闪”）**
   - **根因**：Compose 的 `Color.Transparent` RGB 通道是纯黑 `(0, 0, 0)`，`animateColorAsState` 在 Oklab 色彩空间会同时插值 RGB 与 Alpha；带色底衬（如播放行 `primaryContainer`）向 `Color.Transparent` 淡出时，中段会混出明显发暗发灰的脏色闪一下。
   - **规范**：淡出动画必须保持**同 RGB 仅动画化 Alpha**（`baseColor.copy(alpha = ...)`）。歌曲列表行（[TrackListItem.kt](app/src/main/java/com/startips/xmusic/ui/components/list/TrackListItem.kt)）更应使用**单向高亮策略**：新点播歌曲同 RGB 柔和渐入（`160ms`），上一首失焦时直接 `snapTo(0f)` 与文字颜色/字重同帧干脆退场；按压态底色（`pressOverlayAlpha`）与高亮态完全解耦。
2. **切歌时严禁先将 `coverSeedColor` / `coverPaletteColors` 清零（会导致全页主题二次跳闪）**
   - **根因**：`dynamicCoverColor` 默认开启；若切歌瞬间先同步置 `null`、再等异步封面取色写回，整页会在 `50~200ms` 内发生「旧封面色 → 默认主题色（闪一下）→ 新封面色」双跳（同专辑曲目也会闪），正在退高亮的上一首歌会被牵连闪动。
   - **规范**：[PlaybackManager.kt](app/src/main/java/com/startips/xmusic/playback/PlaybackManager.kt) 在手动切歌与无缝切歌时保留上一首封面主色直至新封面取色完成（仅在无封面/中性色/加载异常时回落默认色），同封面 URL（`shouldReuseCoverPalette`）直接跳过重复提取；同时 `LocalXmusicExtraColors` 必须使用 `compositionLocalOf`（而非 `staticCompositionLocalOf`），避免封面换色触发整棵 App 树全量重组。
3. **点击 Q 弹反馈不能只依赖 `collectIsPressedAsState()`（真机轻点会“完全没动效”）**
   - **根因**：真机手指轻触仅停留 `30~50ms`，在 `indication = null` 下仅靠 `pressed -> 0.97~0.98f` 缩放且立即切页，根本来不及完成缩放肉眼完全不可见；重构拖拽逻辑时极易误删原有点击弹跳。
   - **规范**：切页类入口（`BuiltinPlaylistTile`、`LandscapeBuiltinRow`、我的歌单卡片、歌单广场与搜索歌单卡片）必须保留 `rememberBouncyClickState` / `clickScale`（+ 图标 `iconBoxScale`）及 `140~175ms` 延迟跳转以完整呈现弹跳；高频即刻响应的歌曲行（`TrackListItem`）使用 `rowBouncy.trigger(0L)` 实现 **0 延迟开播 + 完整播完 `0.962f` Q 弹回弹**。
4. **拖拽浮起态严禁添加 `1dp` 描边细线，且必须保持原有圆角几何**
   - **规范**：拖拽卡片/列表行/芯片浮起时，仅通过实底容器色（`surfaceContainerHighest`，防半透明玻璃穿透投影）、软扩散阴影、轻微放大（`1.02~1.05×`）与邻居微缩降透明（`0.80~0.84f`）表达层级，**严禁叠加 `Modifier.border` / `BorderStroke` 描边细线**，且须保持原分段圆角不变形。
5. **自动置顶型列表严禁常驻 `Modifier.animateItem()`**
   - **根因**：「试听列表（`LIST_ID_DEFAULT`）」每次点歌都会把新歌置顶到第 0 位、将上一首挤到第 1 位；若常驻 `animateItem()`，点歌会导致上一首歌跟着下移抖动。
   - **规范**：[MyLibraryScreen.kt](app/src/main/java/com/startips/xmusic/ui/screen/home/MyLibraryScreen.kt) 通过 `shouldAnimateLibraryTrackItem()` 限定「试听列表」仅在拖拽排序或搜索筛选（含收起过渡）期间开启 `animateItem()` 补位回弹动画，常规点歌置顶仍关闭补位动画避免上一首下移抖动。
6. **悬浮导航底座短按微弹、按住/拖动放大 Q 弹与底层触控拦截**
   - **规范**：`BottomNavBar` / `FloatingNavRail` 外框保持不晃动，短按切 Tab 时原位轻幅 Q 弹微放大（`1.016×` 快速鼓起后回弹）；按住（`>= 110ms`）或直接沿主轴拖动切 Tab 时，整个底座原位微微放大 Q 弹浮起（`1.03×`、`dampingRatio = 0.44f`、投影 `6dp → 10dp`），果冻胶囊实时跟手滑移并触发触感震动，松手 Q 弹回位；竖屏底部悬浮区（`FloatingPlayerBar`、`BottomNavBar`、两者 8dp 缝隙及底部安全区留白）须挂一个只监听、不消费的 `pointerInput` 接住触控，防止点击缝隙穿透误触底层列表按钮；**严禁在 `Final` 阶段 `consume()`**，否则手指首个未过阈值的微小移动就会取消子级的点击与横滑切歌。

7. **逐帧动画值只能在布局/绘制阶段读取**
   - **根因**：在组合阶段读取 `Animatable.value`（或让带返回值的 Composable 读取动画状态）会让宿主页面逐帧重组；光晕曾因此在起止瞬间重组整个 `PlayDetailOverlay`，果冻胶囊曾让底栏逐帧重组并重新布局。
   - **规范**：通过 `graphicsLayer {}` / `drawBehind {}` / `AndroidView.update` 读取，或以 `State` / lambda 形式向下传递；果冻胶囊统一使用 `Modifier.jellyPill()`。
8. **横滑/下拉手势不得挂在会被自身位移的图层内侧**
   - **根因**：手势节点随手指平移后，局部坐标的位移会被抵消，速度也会失真。
   - **规范**：`pointerInput` 放在 `graphicsLayer` 位移之外，或换算到窗口坐标再累计；松手判断统一结合距离与速度（`resolveSwipeSkip` / `shouldDismissPlayDetail`）。
9. **页面切换后的主线程隐性开销**
   - **根因**：Compose Content Capture 会在每次换页后于主线程重新登记整页文本（Pixel 10 上约 `10~15ms`），造成切 Tab 必掉一帧。
   - **规范**：`MainActivity` 在 `setContent` 前关闭 `ContentCaptureManager.isEnabled`。首页 Tab 由 `RetainedTabHost` 常驻；页面内的循环动画须检查 `LocalContentActive`，「进入页面」类逻辑须以它为 `LaunchedEffect` 的 key。
10. **同一次点击只震动一次**
   - **规范**：`ExpressiveIconButton` / `SettingsNavRow` 等组件已内置触感，调用方 `onClick` 内不得再次 `haptics.perform()`；需要其他触感类型时传 `clickHaptic`。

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

- **横屏/平板/车机断点**（[XmusicTheme.kt](app/src/main/java/com/startips/xmusic/ui/theme/XmusicTheme.kt) `resolveHorizontalLayout`）：
  - 常规模式：`maxWidthDp >= 600f && maxWidthDp / maxHeightDp > 1.15f`；
  - 车机模式（`carMode = true`）：`maxWidthDp >= 420f && maxWidthDp / maxHeightDp > 1.05f`（防止高缩放车机容器误退回竖屏）；
  - 满足条件时首页切换至左侧 `NavigationRail` + 右侧主内容区，播放详情与「我的列表」切为双栏布局。
- **安全区与系统栏测量**（[XmusicApp.kt](app/src/main/java/com/startips/xmusic/ui/shell/XmusicApp.kt) & [SystemBarSync.kt](app/src/main/java/com/startips/xmusic/ui/theme/SystemBarSync.kt)）：
  - 始终通过 Compose `WindowInsets.statusBars` / `navigationBars` / `ime` / `displayCutout` 与 `LocalHomeBottomInset` 动态预留留白，**严禁硬编码状态栏或手势导航条高度**。
- **多 DP 验收矩阵与触控热区**：
  - 常规手机竖屏（小屏 `360dp`、主流 `393–411dp`、大屏 `430dp+`）、宽屏横屏（`851dp`）及车机大屏（`960–1024dp`）均须保证无横向溢出、无文字截断失效、无底部操作被导航条遮挡；
  - 交互元素（含小型图标/清除键）通过自身尺寸或 `minimumInteractiveComponentSize` / 外扩点击区保证等效触控热区达到 **`>= 44.dp`**。

---

## 8. 反“AI 廉价模板味”与工程红线（Anti-Slop & Do-Not-Do Guardrails）

| 禁止项（DO NOT） | 正确做法（DO） |
| :--- | :--- |
| 在 Composable 中硬编码 `Color(0xFF...)` 静态色值 | 全部从 `MaterialTheme.colorScheme` 与 `LocalXmusicExtraColors.current` 读取，透明变体用 `.copy(alpha = ...)` |
| 使用纯黑 `#000000` 或高饱和 AI 霓虹紫/青外发光渐变 | 暗色用带种子倾向的深炭色阶梯；强调色严格受单种子系统约束 |
| 无意义地“卡片套卡片”、四处堆砌 `shadowElevation` 或给拖拽浮起卡片加 `1dp` 描边细线 | 用 `surfaceContainer*` 色调阶差与留白/分组卡片区分层级；拖拽浮起靠实底容器、软阴影、微放大与邻居降透明表达，保持原有圆角、严禁加描边细线 |
| 用 `animateColorAsState` 把带色背景插值到 `Color.Transparent`（`#00000000`）或切歌先清零 `coverSeedColor` | 退高亮保持同 RGB 仅动画化 Alpha（歌曲行退场直接 `snapTo(0f)`）；切歌保留旧封面色直至新取色完成，`LocalXmusicExtraColors` 使用 `compositionLocalOf` |
| 卡片/歌单/歌曲仅靠 `collectIsPressedAsState()` 提供反馈而删掉 `BouncyClickState` / `clickScale` | 切页类卡片/歌单保留 `rememberBouncyClickState`（+ `140~175ms` 延迟），歌曲行用 `rowBouncy.trigger(0L)` 保证轻触也有清晰 Q 弹反馈且不延迟播放 |
| 在自动置顶型列表（「试听列表」）上常驻 `Modifier.animateItem()` | 仅在显式拖拽排序期间启用 `animateItem()`，避免点歌置顶时上一首跟着位移闪动 |
| 直接使用 `FontWeight.Normal (400)` 写中文主/副文案导致 `MiSans` 发虚偏细 | 副文案统一用 `XmusicSecondaryWeight (450)`，主文案/标签/开关项用 `Medium (500)`，激活态/分组标题用 `SemiBold (600)` |
| 给歌单双行标题套固定高度容器或在子页面二次叠乘 `fontScale` | 歌单卡片标题采用 `14.sp Medium` / `lineHeight = 19.5.sp` / `maxLines = 2` 且不写死高度；DP 缩放仅由 `XmusicTheme` 的 `computeAdaptiveFontBoost` 统一注入 |
| 按钮/标题/Tab 不加 `maxLines = 1` 导致英文折行撑高 | 关键单行文本必须设 `maxLines = 1` + `TextOverflow.Ellipsis` + `Modifier.weight(1f)` |
| 后台或被弹窗遮挡时继续跑高频全屏动画 / 订阅高频流 | 使用 `FluidBackdrop(occluded = ...)`、`collectAsStateWithLifecycle()` 与省电状态监听暂停底层动画，防软件渲染 CPU 打满 |
| 用单调居中大转圈应付加载或空白状态 | 使用 `XmusicLoadingIndicator` 搭配贴合布局的占位提示与清晰可操作的空状态/错误恢复入口 |

---

## 9. UI 改版与验收闭环（Design-to-Code Workflow）

每次在 Xmusic 中新增页面或调整 UI 样式时，按以下 4 步执行闭环：

1. **对齐规范**：动手前先对照本 `DESIGN.md` 确认色彩角色、表面容器层级、圆角/间距与 M3E 组件选型。
2. **按规范编码**：优先复用 `ui/components/m3e/*`（`ExpressiveButton`、`ExpressiveChip`、`XmusicDialog`、`XmusicBottomSheet`、`XmusicSheetHeader`、`XmusicLoadingIndicator`、`XmusicSnackbarHost`、`XmusicFloatingToolbar`）与 `XmusicMotion` / `XmusicSpacing` / `XmusicRadius`，保持中英双语 i18n 文案与安全区适配完整。
3. **单元测试与编译检查**：修改后运行 `./gradlew testDebugUnitTest`（覆盖 `adaptiveFontBoostCurveRespectsDpAndAccessibilityScale` 等主题/排版单测）并验证 Release 编译通过。
4. **双语多 DP 实机/远程验收**：按 [TEST_CASES_V4.md](tools/ui-test/TEST_CASES_V4.md) 流程在远程 Redroid Android 15 环境完成 `compact_360dp`、`xiaomi14u_2k`、`landscape_851dp` 多 DP 与 **简体中文（`zh_cn`）** / **英文（`en_us`）** 双语截图检查，确认 0 文本裁切、0 重叠告警后再清理进程。

> **维护约定**：当 `ui/theme/*`、`ui/components/m3e/*` 或核心导航/播控结构发生设计系统级变更时，须同步更新本 `DESIGN.md`。
