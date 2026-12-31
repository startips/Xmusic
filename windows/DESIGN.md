# Xmusic for Windows UI/UX 设计与动效规范（DESIGN.md）

> 本文档是 **Xmusic for Windows（纯原生 WinUI 3 / C# / Direct3D 11 / Win2D）** 的视觉、材质与动效规范，与 [macOS DESIGN.md](../macos/DESIGN.md) 和 [Android DESIGN.md](../DESIGN.md) 保持同一品牌灵魂，以原生 Windows 11 Fluent 2 材质与 `Windows.UI.Composition` 物理弹簧系统落地。

---

## 1. 材质分层（Fluent 2 Surface Hierarchy）

| 层级 | Windows 实现 | 典型载体 |
| :--- | :--- | :--- |
| **L0 内容基底与柔光漫延** | `MicaBackdrop`（`BaseAlt`，Win10 自动降级为 Acrylic/纯色）+ 顶部柔光氛围渐变 | 搜索、歌单广场、歌单详情 Hero、排行榜、私人电台、曲库与听歌足迹 |
| **L1 悬浮导航与待播卡片** | 无边框标题栏延伸（`ExtendsContentIntoTitleBar`）+ 左侧边栏（228px）+ 播控岛上方悬浮队列卡片（宽 340px，不挤压主内容布局） | 主导航侧边栏、稍后播放悬浮卡片（`Ctrl+Shift+U`） |
| **L2 功能控件亚克力层** | `DesktopAcrylicBackdrop` + 1px 顶部高光描边 + 连续圆角（16–18px） | 底部悬浮播控岛（高 62px，最大宽 760px，距底 14px；滚动区留白 104px）、`Ctrl+K` 命令面板、Mini Player、Toast |
| **L3 沉浸播放页通透玻璃层** | 低不透明度深色磨砂胶囊/圆形按钮 | 沉浸播放页顶栏与播控按钮、歌单封面悬停播放按钮、桌面歌词悬浮控条 |

---

## 2. 色彩与排版

- **6 套品牌种子色**（与 Android / macOS 100% 一致，通过 `theme.id` 同步）：
  - `xmusic` 翡翠绿 `#4DAF7C`（默认） · `ocean` `#3B82CE` · `iris` `#7C5CCC` · `coral` `#DA5C72` · `amber` `#D4842A` · `slate` `#5C7682`
  - 本机专属 `windows.useSystemAccent`：读取 `UISettings.GetColorValue(UIColorType.Accent)`，不写入同步字段 `theme.id`。
- **克制原则**：日常浏览态中种子色仅作 Accent、激活态指示、进度条、微徽章与 8%–14% 弱底染，不铺满整块窗口背景。
- **字体与等宽数字**：系统原生 `Segoe UI Variable` + `Microsoft YaHei UI`；播放时间戳、时长、排名、采样率/码率、均衡器 dB 与统计数字一律启用 `Typography.NumeralAlignment="Tabular"`。
- **中英双语（`zh-CN` / `en-US`）防溢出**：侧边栏、分段控件与微徽章强制单行截断，所有字符串维护于 `Strings/zh-CN/Resources.resw` 与 `Strings/en-US/Resources.resw`，由 `windows/scripts/check_l10n.py` 校验 100% 键对齐。

---

## 3. 动效规范（1:1 对齐 macOS `Motion.swift`）

所有弹簧动画由 `Windows.UI.Composition` 的 `SpringVector3NaturalMotionAnimation` / `SpringScalarNaturalMotionAnimation` 在 DWM 独立合成线程上驱动，原生支持 120Hz/144Hz+ 高刷屏；用户可在设置中切换 `灵动`（`lively`，默认）或 `克制`（`calm`，存为 `windows.interfaceMotion`）。

| Token | 灵动 `lively`（Period / DampingRatio） | 克制 `calm` | 适用场景 |
| :--- | :---: | :---: | :--- |
| `Press` | `300ms / 0.50` | `220ms / 0.80` | `BouncyButton` 按压（80ms 缩至 `0.86`）松手弹簧回弹 |
| `Pop` | `360ms / 0.62` | `280ms / 0.84` | Toast、命令面板、卡片弹入、切歌、图标切换 |
| `Hover` | `280ms / 0.65` | `220ms / 0.80` | 独立控件悬停微抬 |
| `Glide` | `360ms / 0.70` | `280ms / 0.84` | 侧边栏/分段选中胶囊滑动、歌单拖拽排序 |
| `Row` | `240ms / 0.80` | `240ms / 0.80` | 密集列表行悬停高亮（稳重不弹） |
| `Breath` | `500ms / 0.58` | `450ms / 0.82` | 沉浸播放页封面播放/暂停缩放（`1.00 ↔ 0.94`） |
| `Lyric` | `440ms / 0.64` | `420ms / 0.90` | 沉浸歌词当前行聚焦、桌面歌词换行 |
| `CoverOpen` | `460ms / 0.80` | `400ms / 0.94` | 播控岛封面飞入沉浸播放页 |
| `CoverClose` | `400ms / 0.88` | `360ms / 0.96` | 沉浸播放页封面飞回播控岛 |
| `ContentIn` | `420ms / 0.82` | `380ms / 0.94` | 沉浸页文字与控件错开入场（`70ms + order × 30ms`），退场 `120ms` 快出 |

### 关键性能与质感红线

1. **沉浸播放页进退**：常驻挂载 `FluidBgView`（D3D11 `SwapChainPanel`），打开/收起时背景**仅做 Opacity 淡入淡出**，禁止对含流体背景的整页做位移或缩放（避免逐帧重建 SwapChain 掉帧）；封面通过合成层 `Offset` + `Scale` 从播控岛飞入沉浸槽位。
2. **4-Orb 流体背景（`FluidBg.hlsl`）**：1:1 移植 `FluidBg.metal` 域扭曲 + 4-Orb 混合 + IGN 抗色带算法，使用非 sRGB `DXGI_FORMAT_B8G8R8A8_UNORM` 防止发灰；窗口最小化/遮挡/收起时立即停帧。
3. **音乐响应进度条（`ProgressEffectView`）**：`wave`（默认）/ `bars` / `off`，沉浸页 1.6× 放大；通过 Win2D 在 XAML 布局外限 60fps 绘制，悬停/拖动/暂停/省电/减弱动画时 `280ms` 淡回静态细条。
4. **微交互套件**：`LikeBurst`（8 粒子星花 + 3 段缩放关键帧，仅未收藏→收藏触发）、`JellyPill`（选中胶囊轴向拉伸挤压）、`EntranceGate`（仅首屏前 15 项错落弹入）、`RollingNumber`、`TrackSwap`。
5. **减弱动态效果与省电**：实时监听 `UISettings.AnimationsEnabled`（关闭动画时降级为 `160ms` 短淡入淡出、无缩放位移）与 `PowerManager.EnergySaverStatus`。
