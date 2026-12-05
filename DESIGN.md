# Xmusic UI 设计系统与视觉规范（DESIGN.md）

> 本文档是 **Xmusic** 的视觉语言与界面工程单一事实来源（Single Source of Truth），面向人类设计评审与 AI 编码代理。所有新增界面、组件重构与视觉微调均须对齐本规范。

---

## 1. 视觉定位与整体氛围（Visual Identity & Atmosphere）

- **技术基线**：Android-first 裸 React Native `0.73.11` + `react-native-navigation` + 自研 Material 3 Expressive（M3E）动态主题引擎。
  - 动画基于原生 `Animated` API（`useNativeDriver` 优先）与原生自定义视图（如 `XmusicFluidBgView`、`XmusicWavyProgressView`）；不假设 `react-native-reanimated`、`NativeWind` 或 `@react-navigation/*`。
- **整体调性**：**触感化（Tactile）、弹簧物理驱动（Spring-Driven）、色调分层（Tonal-Layered）、专辑封面联动（Cover-Reactive）** 的移动端音乐播放器体验。
  - **信息密度**：日常均衡密度（5/10）——列表清晰易扫视，弹窗/均衡器/统计面板结构克制。
  - **动态表达**：富有弹性的微交互（7/10）——按下形变圆角、连接式胶囊控件、弹性导航指示器与波形进度条。
- **双模式背景架构**（[PageContent.tsx](src/components/PageContent.tsx)、[FluidBackground.tsx](src/components/common/FluidBackground.tsx)）：
  1. **动态流光模式（`theme.dynamicBg`）**：由原生 `XmusicFluidBgView` 渲染 4 光斑（4-orb）环境氛围背景，底色绑定 `m3-background`：
     - 暗色模式：光斑透明度 `[0.38, 0.31, 0.26, 0.22]`，与底色融合比 `0.78`；
     - 亮色模式：光斑透明度 `[0.24, 0.19, 0.16, 0.13]`，与底色融合比 `0.50`；
     - 支持随专辑封面取色（`theme.dynamicCoverColor`），并在 `PlayDetail` 开启音乐频谱律动（`audioReactive={visualizerMode === 'bars' || visualizerMode === 'ribbon'}`）；
     - 具备页面栈感知自动暂停机制，遮罩弹窗/全屏浮层须通过 `acquireFluidPause()` 暂停底层流光渲染，避免冗余 GPU/CPU 消耗。
  2. **静态色调模式**：使用 `m3-surface` / `c-main-background` 与可选主题背景图，保持干净的低对比底衬。

---

## 2. 动态色彩体系（Material 3 Expressive Tonal Color System）

> 核心实现：[m3.ts](src/theme/m3.ts)、[palette.ts](src/theme/palette.ts)、[index.ts](src/theme/index.ts)。

Xmusic 采用 **单种子动态色阶引擎**（`buildM3ThemeColors(primaryColor, isDark)` + `createActiveTheme()`）：整个应用的所有主色、容器色、中性背景阶梯、文字与描边均由单个种子色实时推导，严禁在 UI 组件内硬编码静态十六进制颜色。

### 2.1 内置主题种子（`XMUSIC_THEME_SEEDS`）

| 主题 ID | 中文名称 | 种子色值 | 色相描述 | 适用气质 |
| :--- | :--- | :--- | :--- | :--- |
| `xmusic`（默认） | 翡翠绿（Emerald Mint） | `rgb(77, 175, 124)` (`#4DAF7C`) | 清新低刺眼的中高明度翠绿 | 默认品牌识别色，全天候耐看 |
| `ocean` | 海洋蓝（Ocean Blue） | `rgb(59, 130, 206)` (`#3B82CE`) | 澄澈冷调钴蓝 | 通透、冷静、理性 |
| `iris` | 鸢尾紫（Iris Violet） | `rgb(124, 92, 204)` (`#7C5CCC`) | 克制收敛的紫罗兰（非高饱和霓虹紫） | 夜间沉浸、氛围感 |
| `coral` | 珊瑚粉（Warm Coral） | `rgb(218, 92, 114)` (`#DA5C72`) | 温润玫红珊瑚 | 活力、人声/流行歌单 |
| `amber` | 琥珀金（Golden Amber） | `rgb(212, 132, 42)` (`#D4842A`) | 暖调焦糖琥珀 | 黑胶复古、温暖听感 |
| `slate` | 岩板灰（Cool Slate） | `rgb(92, 118, 130)` (`#5C7682`) | 低饱和青灰 | 极简、专注、专业工具感 |

同时支持用户自定义种子色（`customSeed`）与封面动态取色（`coverPalette`）。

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

- **音质徽章（[Badge.tsx](src/components/common/Badge.tsx)）**：
  - `normal` → `c-badge-primary`（映射 `m3-primary`）
  - `secondary`（如无损 / 24bit FLAC）→ `c-badge-secondary`（映射 `m3-tertiary`）
  - `tertiary`（如 320k 高品质）→ `c-badge-tertiary`（映射 `m3-secondary`）
  - 徽章底色使用 `withAlpha(textColor, theme.isDark ? 0.2 : 0.14)`，克制通透。
- **更新提醒红点**：[Header.tsx](src/screens/Home/Vertical/Header.tsx) 右上角红点使用 `#E53935`（亮）/ `#FF453A`（暗），外圈描边匹配按钮底色 `m3-surface-container`。
- **Token 迁移铁律**：`src/theme/palette.ts` 中的 `c-*` 键仅为历史组件兼容别名；**所有新建或重构组件必须直接使用 `m3-*` 语义色与 `withAlpha()`**。

---

## 3. 排版与双语缩放规范（Typography & Bilingual Scaling）

> 核心实现：[Text.tsx](src/components/common/Text.tsx)、[pixelRatio.ts](src/utils/pixelRatio.ts)。

- **统一文本组件**：界面文字必须使用 `@/components/common/Text` 导出的 `<Text>`、`<AnimatedText>` 或 `<AnimatedColorText>`，禁止直接引入 React Native 原生 `Text`。
- **缩放机制**：`setSpText(size)` 以 `375 × 667` 为设计基准按屏幕宽高比自适应（上限 `1.3x`），并叠加应用内字号倍率 `global.lx.fontSize`。

### 3.1 字号阶梯（Scale Hierarchy）

| 层级角色 | `size`（传参） | 字重（`fontWeight`） | 默认色彩角色 | 典型组件 |
| :--- | :--- | :--- | :--- | :--- |
| 页面主标题（Home / Setting） | `21` / `20` | `'700'` | `m3-on-surface` | [Home Header](src/screens/Home/Vertical/Header.tsx)、[Setting Header](src/screens/Setting/index.tsx) |
| 弹窗 / 面板标题 | `16` | `'600'` / `'700'` | `m3-on-surface` | [Dialog](src/components/common/Dialog.tsx)、[Popup](src/components/common/Popup.tsx) |
| 曲目标题 / 默认正文 | `15` | `'400'`～`'500'` | `m3-on-surface` | `Text` 默认值、[ListItem](src/components/OnlineList/ListItem.tsx) |
| 大按钮 / 输入框 | `14` | `'600'`（按钮）/ `'400'`（输入） | `m3-on-*` / `m3-on-surface` | `ExpressiveButton(lg)`、[Input](src/components/common/Input.tsx) |
| 中按钮 / 排行序号 / 分段选项 | `13`～`13.5` | `'600'`～`'700'`（激活态） | Top3 `m3-primary` / `m3-on-surface-variant` | `ExpressiveButton(md)`、`ExpressiveButtonGroup` |
| 小按钮 / 副标题（歌手·专辑） | `12` | `'500'`～`'600'` | `m3-on-surface-variant` | `ExpressiveButton(sm)`、副标题元数据 |
| 底部导航标签 | `11` | `'700'`（选中）/ `'400'`（未选） | `m3-on-surface` / `m3-on-surface-variant` | [BottomNavBar](src/screens/Home/Vertical/BottomNavBar.tsx) |
| 音质微徽章 | `9` | `'600'` | `c-badge-*` | [Badge](src/components/common/Badge.tsx) |

### 3.2 中英双语（`zh_cn` / `en_us`）与数字排版规则

1. **英文溢出防御**：英文文案通常比简体中文长 `30%–60%`。所有单行标题、按钮、分段选项与底部 Tab 标签**必须**显式声明 `numberOfLines={1}`，且父容器允许 `flexShrink: 1`，防止换行撑破顶栏或按钮高度。
2. **动态数字防抖**：播放时长、总时长、榜单序号、听歌统计、均衡器频段 dB 值等实时跳变或对齐数字，统一使用 `fontVariant: ['tabular-nums']`（见 `ProgressBar.tsx`、`PlayInfo.tsx`、`EqualizerModal`、`ListeningStatsModal`）。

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

1. **M3E 基础组件库**（`src/components/common/m3e/`）：
   - `ExpressiveButton`：4 种变体 `filled`（`m3-primary`）、`tonal`（`m3-primary-container`）、`secondary`（`m3-secondary-container`）、`surface`（`m3-surface-container-highest`）；3 档尺寸 `sm`（高 `30`）/ `md`（高 `36`）/ `lg`（高 `42`）。
   - `ExpressiveIconButton`：默认 `36dp`（顶栏常用 `40dp` / `36dp`），带 `hitSlop={4}`。
   - `ExpressiveSwitch`：`48 × 28` 跑道胶囊，按压态滑块膨胀形变，激活态内置纯 `View` 对勾。
   - `ExpressiveButtonGroup` & `SegmentedCardGroup`/`SegmentedCardItem`：用于排序/类型切换与分组设置卡片。
2. **主界面框架（Home Shell）**：
   - **顶栏**：高 `scaleSizeH(52) + statusBarHeight`，左右 `paddingHorizontal: 14`，左侧页面大标题，右侧动态场景配件（搜索类型选择 / 歌单打开 / 听歌统计）+ 设置圆形按钮。
   - **悬浮 `PlayerBar`**：`marginHorizontal: 10`，`borderRadius: 22`，底部距导航栏 `8dp`（无底栏时 `14 + navBarHeight`），`common.autoHidePlayBar` 开启且键盘弹出时自动隐藏。
   - **4-Tab `BottomNavBar`**：`nav_search`、`nav_songlist`、`nav_top`、`nav_love`，激活胶囊尺寸 `scaleSizeW(58) × scaleSizeH(30)`，底色 `m3-surface-container-low`，底部安全 padding `8 + navBarHeight`。
3. **音乐列表行**（[ListItem.tsx](src/components/OnlineList/ListItem.tsx)）：
   - 行高 `scaleSizeH(LIST_ITEM_HEIGHT)`（`62`）；扁平无框分隔，不使用重阴影卡片；
   - 选中态背景 `m3-primary-container`（文字切至 `m3-on-primary-container`），水波纹 `withAlpha(theme['m3-primary'], 0.14)`；
   - 榜单前三序号使用 `m3-primary` 高亮，音质标签复用 `<Badge>`。
4. **沉浸播放详情页**（[PlayDetail/index.tsx](src/screens/PlayDetail/index.tsx)）：
   - 开启 `horizontalSafeArea={false}` 与条件式 `audioReactive` 流光背景；
   - 集成本地 `WavyProgressBar`、连接翼型 `SpringControlButton` 与歌词/封面联动过渡。
5. **弹窗、抽屉与输入**（[Dialog.tsx](src/components/common/Dialog.tsx)、[Popup.tsx](src/components/common/Popup.tsx)、[Input.tsx](src/components/common/Input.tsx)）：
   - `Dialog`：宽 `72%–90%`、最大高 `78%`，避让键盘 `paddingBottom: keyboardShown ? keyboardHeight : 16`，右上角配 `30dp` `ExpressiveIconButton` 关闭键；
   - `Popup`：支持 `top / left / right / bottom` 四向抽屉与手势下拉关闭，弹出期间自动调用 `acquireFluidPause()`；
   - `Input`：透明下划线，光标/选区绑定 `m3-primary`，占位符使用 `m3-on-surface-variant`，输入前调用 `notifyImeOpening()` 防止窗口尺寸误测。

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
| 直接从 `react-native` 引入原生 `Text` | 统一使用 `@/components/common/Text` 以接入 `setSpText` 与全局字号 |
| 按钮/标题/Tab 不加 `numberOfLines={1}` 导致英文折行撑高 | 关键单行文本必须设 `numberOfLines={1}` + `flexShrink: 1` |
| 引入 `vw`/`vh`、`box-shadow`、`:hover` 或未安装的库（`reanimated` / `NativeWind`） | 使用 RN Flexbox、`Platform` 样式与 `Animated` + `M3Motion` |
| 后台或被弹窗遮挡时继续跑高频全屏动画 | 使用页面焦点/栈顶状态与 `acquireFluidPause()` 暂停底层动画，防软件渲染 CPU 打满 |
| 用单调居中大转圈应付加载或空白状态 | 提供贴合布局的骨架/占位提示与清晰可操作的空状态/错误恢复入口 |

---

## 9. UI 改版与验收闭环（Design-to-Code Workflow）

每次在 Xmusic 中新增页面或调整 UI 样式时，按以下 4 步执行闭环：

1. **对齐规范**：动手前先对照本 `DESIGN.md` 确认色彩角色、表面容器层级、圆角/间距与 M3E 组件选型；若需要同时探索全新版式，可参考 `AGENTS.md` 中的设计与工程约束。
2. **按规范编码**：优先复用 `src/components/common/m3e/*`、`Text`、`Dialog`、`Popup` 与 `M3Motion` / `M3Spacing` / `M3Radius`，保持中英双语 i18n 文案与安全区适配完整。
3. **静态检查**：修改后运行 `npm run lint` 与 TypeScript 类型检查（`npx tsc --noEmit`），确保无类型或样式规范报错。
4. **双语多 DP 实机/远程验收**：按 [AGENTS.md](AGENTS.md) 与 [xmusic-ui-test SKILL.md](.agents/skills/xmusic-ui-test/SKILL.md) 流程在 `us-oracle-02` Redroid Android 15 环境完成 **简体中文（`zh_cn`）** 与 **英文（`en_us`）** 双语、多 DP 尺寸截图检查，确认无文本截断、重叠或遮挡后再清理进程。

> **维护约定**：当 `src/theme/*`、`src/components/common/m3e/*` 或核心导航/播控结构发生设计系统级变更时，须同步更新本 `DESIGN.md`。
