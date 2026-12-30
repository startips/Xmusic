# Xmusic for macOS UI/UX 设计系统与视觉规范（DESIGN.md）

> 本文档是 **Xmusic for macOS（纯原生 Swift / SwiftUI / AppKit / Metal）** 的视觉与交互单一事实来源（Single Source of Truth），面向人类设计评审与 AI 编码代理。所有页面、窗口、悬浮层与微交互实现均须对齐本规范。
>
> 与 Android 端 [DESIGN.md](../DESIGN.md)（Material 3 Expressive）的关系：**同一品牌灵魂，彻底原生的平台壳层**——严禁将 Android M3E 的拇指触控控件、大面积不透明 Tonal 色块或底部抽屉生搬硬套到 macOS。

---

## 1. 视觉定位与美学基调（Visual Identity & Atmosphere）

- **技术基线**：纯原生 **Swift + SwiftUI + AppKit（必要桥接）+ Metal Shader (MSL)**，原生面向 **macOS 26 Tahoe+**（`deploymentTarget: 26.0`，CI `runs-on: macos-26` + Xcode 26 SDK），全面采用 Apple **Liquid Glass（液态玻璃）** 材质与交互体系（不保留旧版 macOS 14/15 兼容壳层）。
- **核心设计配方（「Apple Music Tahoe 原生液态玻璃 × 精工效率 × 沉浸氛围」）**：
  1. **日常浏览态（Pure Apple Music Tahoe Liquid Glass）**：
     - 窗口采用 `.hiddenTitleBar` + `.windowToolbarStyle(.unified(showsTitle: false))`，左侧边栏由系统渲染为悬浮 Liquid Glass 侧栏，顶部工具栏按钮自动聚合为液态玻璃胶囊；
     - 主内容区采用原生窗口背景搭配页面顶部的 `LiquidGlassHeroBackdrop`（柔光模糊封面氛围 + `.backgroundExtensionEffect()`），使色彩自然漫延至悬浮液态玻璃侧边栏与顶栏之下；
     - 所有滚动视图启用 `.scrollEdgeEffectStyle(.soft, for: .all)` 并为底部预留 `104pt` 滚动尾距，让歌曲行与歌单封面**真实滚过底部悬浮液态玻璃播控岛下方**，产生实时折射通透感；
     - 搜索框、音源切换、榜单/流派胶囊、主要操作按钮统一采用 `GlassEffectContainer` + `.glassEffect(.regular.interactive(), in: ...)` 与 `.buttonStyle(.glass / .glassProminent)`，彻底告别传统灰色分段框与生硬边框按钮。
  2. **沉浸播放态与桌面常驻态（流体光斑 × 透明液态玻璃）**：
     - 展开沉浸播放页时，保留 **Metal 4-Orb 流体封面光晕**（含 IGN 抗色带算法），顶栏与底部播控按钮采用 HIG 推荐的 **`.glassEffect(.clear.interactive())`** 透明液态玻璃变体，歌词流采用原生 `.onScrollPhaseChange` 与 `AttributedString` 逐字渐亮；
     - 悬浮迷你播控窗（`MiniPlayerPanel`）、桌面悬浮歌词控制胶囊（`DesktopLyricsPanel`）、`⌘K` 命令面板与 Toast 气泡统一采用原生 Liquid Glass 容器。
- **反“安卓移植感”核心原则**：
  - 指针优先（Pointer-first）+ 键盘优先（Keyboard-first），而不是拇指热区优先；
  - 导航用左侧边栏（`NavigationSplitView`），辅助视图用**悬浮卡片**与 **Popover**，设置用**独立标准 macOS 设置窗口（`⌘,`）**，绝不使用手机式 BottomSheet；
  - 默认主操作靠右键上下文菜单、悬停行内快捷按钮与快捷键触发，列表行不常驻喧宾夺主的巨型按钮。

---

## 2. 色彩、材质与暗色校准体系（Color, Material & Surface Hierarchy）

### 2.1 品牌种子色与 Accent 约束

完整传承 Android 端 [XmusicThemeSeed.kt](../app/src/main/java/com/startips/xmusic/ui/theme/XmusicThemeSeed.kt) 的 6 套克制种子色（通过云同步 `settings` 的 `theme.id` 跨端互通），同时新增 macOS 本机外观选项 **`跟随系统强调色`（`Color.accentColor`）**：

| 主题 ID | 中文名称 | 种子色值 | macOS 使用角色 |
| :--- | :--- | :--- | :--- |
| `xmusic`（默认） | 翡翠绿（Emerald Mint） | `#4DAF7C` | 默认 Accent、播放态高亮、活跃歌词、进度条与开关 |
| `ocean` | 海洋蓝（Ocean Blue） | `#3B82CE` | 通透理性冷调强调色 |
| `iris` | 鸢尾紫（Iris Violet） | `#7C5CCC` | 夜间氛围感强调色 |
| `coral` | 珊瑚粉（Warm Coral） | `#DA5C72` | 温润人声流行强调色 |
| `amber` | 琥珀金（Golden Amber） | `#D4842A` | 复古黑胶暖调强调色 |
| `slate` | 岩板灰（Cool Slate） | `#5C7682` | 极简专业音频工具感 |
| `macos.useSystemAccent`（本机开关） | 跟随系统强调色 | `Color.accentColor` | 仅存 macOS 本机（不同步），避免写入 `theme.id` |

> **跨端同步兼容提醒**：Android 端仅识别上述 6 个固定种子 ID 及 Material You 专属 ID `dynamic`（未知 `theme.id` 会静默回退为 `xmusic` 翡翠绿）。因此 macOS 启用「跟随系统强调色」时应写入本机排除同步键 `macos.useSystemAccent = true`，同步字段 `theme.id` 仍保留 6 套之一。

> **关键纪律（与 Android M3E 的本质区别）**：在 macOS 浏览态界面中，种子色只作为 **Accent / 激活态指示 / 进度条 / 音质微徽章 / 选中态微弱底染（8%–14% alpha）**，**绝不用种子色大面积填充窗口背景或卡片容器**。

### 2.2 Liquid Glass 材质分层（macOS 26 Tahoe Surface Hierarchy）

遵循 Apple HIG 严格分层纪律：**底层呈现饱满内容，浮层与控制面使用 Liquid Glass**：

| 层级 | 实现方式 | 典型载体 |
| :--- | :--- | :--- |
| **L0 内容基底与无界漫延层** | `Color(nsColor: .windowBackgroundColor)` + `LiquidGlassHeroBackdrop`（`.backgroundExtensionEffect()`） | 搜索、歌单广场、歌单详情 Hero、排行榜、私人漫游、曲库与听歌足迹 |
| **L1 悬浮导航与检视层** | `.listStyle(.sidebar)` + `QueueCardHost` + `.scrollEdgeEffectStyle(.soft, for: .all)` | 左侧悬浮液态玻璃侧边栏、播控岛上方的稍后播放卡片（不占栏宽，开合时主内容不重排） |
| **L2 功能控件液态玻璃层** | `GlassEffectContainer` + `.glassEffect(.regular.interactive(), in: .capsule / .circle)`、`.buttonStyle(.glass / .glassProminent)` | 底部悬浮播控岛（Floating Player Island）、悬浮搜索胶囊、音源切换胶囊、Hero 主按钮、`⌘K` 命令面板、Mini Player、Toast |
| **L3 富媒体深色透明玻璃层** | `.glassEffect(.clear.interactive(), in: .capsule / .circle)` | 沉浸播放页顶栏/播控按钮、歌单封面悬停播放键与播放量徽章、桌面歌词悬浮控制条 |

### 2.3 语义色与音质微徽章

- **正文与次级文字**：浅色主文 `#1C1D1F` / 次文 `#636870`；深色主文 `#E5E7EB`（禁用刺眼纯白 `#FFFFFF`）/ 次文 `#9AA1AA`。
- **音质徽章（`HR` / `SQ` / `HQ`）**：
  - `HR`（24-bit Hi-Res FLAC）与 `SQ`（FLAC / 无损）：使用种子补色或暖金色系，底色 `alpha = 0.14`（暗色 `0.18`），`9.5pt Semibold`，高度 `16pt`，圆角 `4pt`；
  - `HQ`（320k 高品质）：低饱和青灰/次强调色，同样克制通透。
- **状态色**：收藏红心 `#E5484D`（暗 `#FF5A60`）；错误/失效 `#D9383A`（暗 `#FF6961`）；在线/已同步绿 `#30A46C`。

---

## 3. 排版、字阶与中英双语规范（Typography & Localization）

### 3.1 字体族与数字对齐

- **系统原生字体**：全程使用 `.system(...)`（自动映射英文 **SF Pro** + 简体中文 **PingFang SC** + 繁体中文 **PingFang TC**），不做 Android 端针对 MiSans 的手工字重偏移。
- **等宽数字铁律**：播放时间戳、歌曲时长、榜单排名、采样率/码率（`96kHz / 24-bit`）、均衡器 dB 值、听歌统计数字一律附加 `.monospacedDigit()`，杜绝实时跳动抖动。

### 3.2 macOS 字号与字重阶梯

| 语义角色 | 字号（`pt`） | 字重 | 行高 / 说明 | 典型用途 |
| :--- | :---: | :--- | :--- | :--- |
| `pageTitle` | `22` | `Bold` | 单行截断 | 主区顶部页面标题（搜索 / 歌单广场 / 排行榜 / 歌单名） |
| `sectionTitle` | `15` | `Semibold` | 单行截断 | 页面分组小节标题、稍后播放卡片标题 |
| `bodyPrimary` | `13` | `Medium` | 默认列表歌名 | 曲库/搜索列表主歌名、侧边栏导航项、常规设置项 |
| `bodySecondary` | `12` | `Regular` | 次级灰阶 | 歌手名、专辑名、副说明、歌单作者 |
| `caption` | `11` | `Regular` | 辅助元信息 | 时长、序号、播放量、状态栏提示、脚注 |
| `microBadge` | `9.5` | `Semibold` | 单行不换行 | `HR`/`SQ`/`HQ` 音质徽章、音源标签（`WY`/`TX`/`KW`/`KG`/`MG`） |
| `lyricActive` | `26–30` | `Bold` | 随窗口宽度平滑响应 | 沉浸播放页当前活跃逐字歌词行 |
| `lyricInactive` | `18–20` | `Semibold` | 不透明度 `0.38` + 轻微景深模糊 | 沉浸播放页非活跃歌词行 |
| `lyricSub` | `14–15` | `Medium` | 不透明度 `0.62` | 歌词翻译与罗马音副行 |

### 3.3 中英双语（`zh-Hans` / `en`）防溢出纪律

- 所有侧边栏项、工具栏分段控件（Segmented Picker）、音质/音源芯片、歌单标题必须显式限制 `.lineLimit(1)` + `.truncationMode(.tail)`（歌单网格卡片标题固定 `.lineLimit(2)` 且不锁死固定像素高度）。
- 英文文案长度通常超出中文 `30%–60%`：侧边栏默认宽度 `220pt`（可拖拽 `190–280pt`），工具栏操作优先用「图标 + Tooltip（`.help(...)`）」，避免硬塞长英文文本导致工具栏折叠溢出。

---

## 4. 窗口体系与核心页面蓝图（Window & Layout Architecture）

### 4.1 窗口形态矩阵

| 窗口 / 场景 | SwiftUI Scene 类型 | 尺寸规范 | 职责 |
| :--- | :--- | :--- | :--- |
| **主窗口（Main Window）** | `Window("Xmusic", id: "main")`（真单主窗，`.hiddenTitleBar` + `.windowToolbarStyle(.unified(showsTitle: false))`） | 默认 `1240 × 800`，最小 `880 × 600` | 曲库、发现、搜索、悬浮液态玻璃播控岛、沉浸播放层与稍后播放卡片；默认点红灯关闭后隐藏窗口并常驻菜单栏继续播歌 |
| **设置窗口（Settings）** | `Settings`（`⌘,`） | 固定宽 `720`，高度 `420–640` | 常规与外观、音频与歌词、均衡器、自定义源、云同步、存储与备份、运行时日志、关于 |
| **悬浮桌面歌词窗（Desktop Lyric）** | `NSPanel`（`.nonactivatingPanel`, `.floating`） | 默认 `680 × 118`，可拖拽与锁定穿透 | 全桌面置顶双行逐字歌词，悬停浮现 `.clear` 液态玻璃控条、锁定后点击穿透 |
| **菜单栏常驻项（Menu Bar）** | `NSStatusItem` + `NSPopover` | 菜单栏单行滚动歌词 + `288pt` 弹窗 | 菜单栏实时歌词 + 点击弹出极简封面播控卡片 |
| **迷你播控窗（Mini Player）** | `NSPanel`（`⇧⌘M`） | `332 × 98`（Liquid Glass 圆角卡片） | 专注工作时的悬浮液态玻璃封面小卡片，带同心圆角封面与内嵌胶囊进度条 |

### 4.2 主窗口骨架

```text
┌───────────────────┬──────────────────────────────────────────────────────────────────────┐
│ ● ● ●             │  [搜索框 / ⌘K 快捷入口]    [音源筛选]                                │
├───────────────────┼──────────────────────────────────────────────────────────────────────┤
│                   │                                                                      │
│  发现             │   主内容区 (Main Content)                                            │
│   · 搜索          │   - 搜索 / 歌单网格 / 榜单 / 曲库多列表格                            │
│   · 歌单广场      │   - 行高 40–44pt，支持 Hover 播控图标                                │
│   · 排行榜        │   - ⌘/⇧ 多选 + 右键菜单                    ┌────────────────────┐    │
│   · 私人电台      │   - 拖拽入歌单                             │ 稍后播放卡片       │    │
│                   │                                            │ (悬浮 ⌥⌘U)         │    │
│  我的曲库         │                                            │  · 当前歌曲        │    │
│   · 我喜欢        │                                            │  · 后续队列        │    │
│   · 本地音乐      │                                            └────────────────────┘    │
│   · 已下载        │                                                                      │
│   · 听歌足迹      │                                                                      │
│                   │   ┌────────────────────────────────────────────────────────┐         │
│  自建歌单 (+)     │   │ [封面] 歌名·歌手      ◄ ▶ ►      ♥  评论  模式  [队列] │         │
│   · 歌单 A        │   └────────────────────────────────────────────────────────┘         │
│   · 歌单 B        │      悬浮毛玻璃播控岛 (Floating Glass Dock)                          │
│                   │                                                                      │
└───────────────────┴──────────────────────────────────────────────────────────────────────┘
```

### 4.3 核心页面交互规范

1. **高效率多列曲库与搜索列表**（核心桌面生产力区）：
   - 单行高度 **`42pt`**（紧凑模式 `36pt`），斑马纹或极轻 Hover 底色（`alpha = 0.05`）；
   - 列布局：`# / 封面(32×32, 圆角 6pt)` · `歌名 + 音质/音源微徽章` · `歌手` · `专辑` · `时长（tnum）`；
   - **双击即播**；鼠标悬停在行上时，左侧封面叠加半透明播放图标，右侧浮现「红心收藏」「下一首播放」「更多 `···`」三个克制图标；
   - 原生右键上下文菜单覆盖：播放、下一首播放、收藏、添加到歌单（二级子菜单）、切换音源、查看评论、下载、编辑本地标签、在 Finder 中显示（本地/已下载文件）。
2. **底部悬浮毛玻璃播控岛（Floating Glass Dock）**：
   - 悬浮于主内容区底部中央（距底 `14pt`，最大宽 `760pt`，高度 `62pt`，连续圆角 `18pt`），采用 `L3` 悬浮毛玻璃材质；
   - **左区**：`44 × 44` 封面（圆角 `8pt`，点击平滑展开沉浸播放页）+ 歌名/歌手或单行实时歌词滚动；
   - **中区**：播放模式、上一曲、主播放/暂停（克制圆形 `34pt`）、下一曲、收藏红心；底部内嵌极细交互式进度条（`3pt`，悬停增粗至 `5pt` 并带时间戳气泡，播放时默认为随低频起伏的液态波浪，见 5.3）；
   - **右区**：音质/格式胶囊（如 `FLAC · 96kHz`，点击弹出音质与音频信号链 Popover）、音量滑块、歌词开关、稍后播放卡片开关（`⌥⌘U`；宽 `340pt`，最高占窗口约七成，打开时定位到当前歌曲，点外部或 `Esc` 关闭）。
3. **沉浸式播放视图（Immersive Now Playing Overlay）**：
   - 封面从悬浮播控岛飞出放大、背景淡入覆盖主窗口（支持 `Esc` 或左上角收起，亦支持真全屏 `⌃⌘F`）；
   - **背景**：全屏 Metal 4-Orb 流体渐变背景（移植 [FluidBgView.kt](../app/src/main/java/com/startips/xmusic/ui/view/FluidBgView.kt) 的 `FLUID_AGSL_SRC` 为 MSL，含 IGN 抗色带抖动与窗口最小化/遮挡自动停帧；`MTKView` 须用非 sRGB 像素格式如 `bgra8Unorm` 或在着色器内做 sRGB→Linear 转换以防发灰，且音频律动包络与 Orb 位移动画需同步移植 `FluidBgView.kt` 的 CPU 绘制逻辑）；
   - **双栏构图**：
     - **左栏（42%）**：大尺寸专辑封面（连续圆角 `16pt`，带柔和环境投影 + 播放/暂停微缩放 `1.00 ↔ 0.94`）、歌名/歌手、集成实时频谱的精致进度条（与播控岛同款液态波浪，见 5.3）、播控与音质/EQ/定时/换源快捷栏；
     - **右栏（58%）**：Apple Music 级大字逐字歌词流（当前行字级渐亮推进、非活跃行轻微景深衰减、支持点击任意行跳转进度、鼠标滚动浏览时自动暂停跟随并浮现“回到当前行”胶囊）。
4. **`⌘K` 全局命令面板（Raycast 风格）**：
   - 任意界面按下 `⌘K` 居中浮现磨砂命令框（`560pt` 宽），支持：即时搜索歌曲/本地曲库、快速跳转歌单、切换均衡器方案、启停私人电台、切换浅色/深色主题、一键触发云同步。
5. **拖拽与系统生态集成**：
   - 拖入本地音频文件/文件夹 → 自动加入并扫描本地曲库；
   - 拖入 `.js` 文件 → 弹出确认导入自定义源；
   - 拖入 `.json` / `.lxmc` 文件 → 识别为全量备份或单歌单导入；
   - 支持直接将曲库中的歌曲拖拽到左侧边栏的任意自建歌单完成添加/排序。

---

## 5. 圆角、间距与动效规范（Geometry & Motion）

### 5.1 连续圆角（`.continuous`）与 4pt 网格

- 所有圆角一律采用 Apple 标志性 **Squircle 连续曲线（`RoundedRectangle(cornerRadius: r, style: .continuous)`）**：
  - 微徽章：`4pt` · 列表行选中/悬停底 & 封面缩略图：`6–8pt` · 按钮/输入框：`8pt` · 歌单卡片：`12pt` · 悬浮播控岛 & 沉浸大封面：`16–18pt` · 命令面板/弹窗：`14–16pt`。
- 间距基于 `4pt` 网格：`4 / 8 / 12 / 16 / 20 / 24`。

### 5.2 动效手感：控件可弹，内容求稳

所有弹簧统一取自 `Motion`（`Visuals/Motion.swift`），不要在视图里手写数值。用户可在设置中选择 `灵动`（默认）或 `克制`（`macos.interfaceMotion`，仅本机）：

| 参数 | 灵动（response / damping） | 克制 | 适用场景 |
| :--- | :--- | :--- | :--- |
| `press` | `0.30 / 0.50` | `0.22 / 0.80` | 按钮松手回弹（`BouncyButtonStyle`） |
| `pop` | `0.36 / 0.62` | `0.28 / 0.84` | Toast、命令面板、卡片弹入、切歌、图标变形 |
| `hover` | `0.28 / 0.65` | `0.22 / 0.80` | 独立控件悬停 |
| `glide` | `0.36 / 0.70` | `0.28 / 0.84` | 选中胶囊滑动（配合 `jelly` 拉伸）、拖拽排序 |
| `row` | `0.24 / 0.80` | 相同 | 密集列表悬停高亮 |
| `breath` | `0.50 / 0.58` | `0.45 / 0.82` | 沉浸播放页封面播放/暂停缩放 |
| `lyric` | `0.44 / 0.64` | `0.42 / 0.90` | 当前歌词行聚焦、桌面歌词换行 |

- **不弹的地方**：歌曲列表行、正文、设置页，以及评论抽屉等满幅界面（过冲会露出边缘），后者沿用 `0.28 / 0.90`。
- **沉浸播放页进退**（`NowPlayingTransition.swift`）：封面在播控岛与播放页之间飞行，背景只做淡入淡出，文字与控件错开浮现、先行退场。**禁止整体位移或缩放该页面**：会让 Metal 背景逐帧改变尺寸并在主线程等待画布，造成明显掉帧。歌词列表须在动画开始前创建完成。
- **只播一次**：卡片弹入仅限新一批数据的首屏（`EntranceGate`），滚动与返回不重播；点赞光点仅在同一首歌由未收藏变为收藏时触发。
- **减弱动态效果**：系统开启后 `Motion` 自动改用短淡入淡出，取消缩放与位移转场。
- **节能与减弱动态效果**：完整监听 `accessibilityReduceMotion` 与 `NSProcessInfo.processInfo.isLowPowerModeEnabled`；窗口处于后台、最小化或被其他全屏空间遮挡时，强制暂停 Metal 流体背景与频谱帧回调，保证后台播歌 CPU 占用极低。

### 5.3 播放条动效（`ProgressEffectLayer`）

悬浮播控岛与沉浸播放页始终使用同一种动效，沉浸页按 `1.6` 倍等比放大；颜色分别取强调色与白色。设置项 `macos.progressEffect`（仅本机）：`wave` 液态波浪（默认）/ `bars` 频谱胶囊 / `off` 静态细条。

- 悬停、拖动、暂停、加载、减弱动态效果或低电量模式下，`0.28s` 淡回静态细条；拖动与时间气泡始终作用于静态细条。
- 使用 `CAShapeLayer` + `CADisplayLink`（上限 60fps）绘制，避免逐帧触发 SwiftUI 重算；窗口不可见或所在界面被遮挡时停帧并注销频谱订阅。同一时刻只允许一处采样频谱（采样会推进分析器的平滑状态）。
- `AVPlayer` 兜底播放没有频谱数据，改用固定的轻微波动。

---

## 6. 键盘快捷键体系（Keyboard Shortcuts）

桌面端核心竞争力之一，所有快捷键同步暴露在顶部原生 macOS 菜单栏（`File / Edit / Playback / View / Window`）中供用户随时查阅：

| 快捷键 | 功能 | 快捷键 | 功能 |
| :--- | :--- | :--- | :--- |
| `Space` | 播放 / 暂停（非输入焦点时） | `⌘K` | 打开全局命令面板 |
| `⌘←` / `⌘→` | 上一曲 / 下一曲 | `⌘F` | 聚焦当前页搜索 / 曲库过滤 |
| `⌥←` / `⌥→` | 快退 / 快进 5 秒（非输入焦点时） | `⌘L` | 收藏 / 取消收藏当前歌曲 |
| `⌘↑` / `⌘↓` | 音量 +5% / -5% | `⌘⇧L` | 切换桌面悬浮歌词显示 |
| `⌘⇧M` | 打开 / 切换迷你播控窗 | `⌥⌘U` | 展开 / 收起右侧播放队列栏（对齐 Apple Music；避开系统 `⌘⇧Q` 注销、`⌥⌘Q` 退出关窗、`⌃⌘Q` 锁屏） |
| `⌘1`–`⌘5` | 切换侧边栏主视图（搜索 / 歌单广场 / 排行榜 / 私人电台 / 我喜欢） | `⌘,` | 打开独立设置窗口 |
| `⌘R` | 触发一次云同步 / 刷新当前页 | `Esc` | 退出沉浸播放页 / 关闭命令面板 |

---

## 7. 反“安卓套壳 / AI 廉价味”红线（Do-Not-Do Guardrails）

| 禁止项（DO NOT） | 正确做法（DO） |
| :--- | :--- |
| 把 Android M3E 的大圆角药丸按钮、5 级 Tonal 色块或 BottomSheet 搬到 macOS | 使用原生 Vibrancy 材质、悬浮卡片、Popover 与独立 `Settings` 窗口 |
| 用纯黑 `#000000` 背景或刺眼霓虹发光渐变充当高级感 | 暗色采用 `#151617` 深炭灰基底，封面流光仅在沉浸播放态克制呈现 |
| 在 14"/27" 屏幕上沿用手机式单列 `58pt` 超大列表行 | 采用 `40–42pt` 多列紧凑曲库表格 + 悬停快捷操作 + 右键上下文菜单 |
| 忽略鼠标悬停态、快捷键、拖拽导入与右键菜单 | 把 Hover 反馈、完整菜单栏快捷键、拖拽入歌单/导入作为一等体验 |
| 窗口隐藏、最小化或处于省电模式时仍在后台以 60–120fps 刷 Metal/频谱 | 绑定窗口可见性（`NSWindow.occlusionState`）与省电状态自动停帧 |
| 硬编码十六进制颜色或写死单语文本宽度 | 全部使用语义 Color Token + `Localizable.xcstrings` 中英双语 + 单行省略约束 |

---

## 8. 验收闭环（Local Mac + GitHub Actions）

每次新增页面或调整视觉样式须完成以下验证：

1. **三档窗口尺寸检查**：紧凑 `960 × 640`、标准 `1280 × 800`、宽屏 `1600 × 960` 均无控件重叠、无文字裁切、无横向滚动溢出；
2. **四象限外观与双语矩阵**：简体中文（`zh-Hans`）× 英文（`en`）× 浅色（Light）× 深色（Dark）全部核验；
3. **自动截屏回归**：通过本地 `xcodebuild test` 与 GitHub Actions `macos-latest` 运行 XCUITest 自动抓取各主界面与弹窗截图并归档检查；
4. **真机交互与能效验收**：在本地 Mac 实测 Metal 流体 120Hz 流畅度、菜单栏/悬浮歌词穿透点击、快捷键与窗口遮挡后 CPU 回落至低占空比。
