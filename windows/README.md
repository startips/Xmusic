# Xmusic for Windows

面向 Windows 11 / Windows 10（`x64`，`net9.0` NativeAOT）的 **纯原生 WinUI 3 / C# / Direct3D 11 / Win2D / WASAPI** Xmusic 客户端，复用统一 Rust 跨平台音源底座 [startips/xmusic-sdk](https://github.com/startips/xmusic-sdk)（`xmusic_sdk_ffi-windows-x86_64.dll`，`wasmi` + `QuickJS-NG`），并与 Android / macOS 端共享 [Xmusic Cloud Sync](../sync-server/README.md) 6 模块双向云同步及自定义音源协议。

---

## 核心文档

- **[视觉、动效与交互设计规范（DESIGN.md）](./DESIGN.md)**：Windows 11 Fluent 2（Mica / Acrylic）材质体系、与 macOS `Motion.swift` 1:1 对齐的 `Windows.UI.Composition` 弹簧系统、HLSL 4-Orb 流体背景、Win2D 波浪/频谱进度条与 Win32 分层桌面悬浮歌词规范。
- **[系统架构与实施方案（ARCHITECTURE.md）](./ARCHITECTURE.md)**：`Xmusic.Core`（零 UI 纯 .NET 类库）与 `Xmusic.App`（WinUI 3 宿主）分层、WASAPI + 64-bit DSP、UniFFI `xmusic-sdk` 桥接与 DNS/SSRF 防护、NativeAOT 体积优化、Velopack 自动更新与 CI/CD 隔离方案。

---

## 目录说明

| 路径 | 职责 |
| :--- | :--- |
| `src/Xmusic.Core/` | 平台无关纯 .NET 9 核心层（领域模型、SQLite WAL 存储、6 模块双向云同步 + DPAPI、多源自动切源熔断池、私人电台、6 套品牌种子色、64-bit 浮点 5 段 EQ DSP、1024-pt FFT 频谱、TUN/代理兼容 SSRF 校验器与歌词解析），支持任意 OS 执行 `dotnet test` |
| `src/Xmusic.Core.Tests/` | xUnit 核心单元测试（对齐 Android / macOS 跨端契约、存储溢出、云同步、多源熔断、私人电台与 DSP 参数） |
| `src/Xmusic.App/` | WinUI 3 主应用（`Motion` 合成层弹簧与微交互、Win2D GPU 4-Orb 流体背景与柔和波形进度条、封面飞入沉浸页、WASAPI 共享/独占后端、Win32 分层桌面歌词/系统托盘/全局热键/Mini Player/`Ctrl+K` 命令面板、`Strings/zh-CN` & `en-US`） |
| `scripts/` | 中英双语校验（`check_l10n.py`）、`xmusic-sdk` 拉取（`fetch_sdk.ps1`）、Velopack 打包与语言包裁剪（`package_velopack.ps1`）、Feed 清理（`prune_feed.py`）及自动化 UIA 冒烟与截屏测试（`ui_smoke_test.py`） |

---

## 本地构建与测试（Windows 10/11 + .NET 9 SDK）

```powershell
# 1. 校验中英双语键 100% 对齐
python windows/scripts/check_l10n.py

# 2. 运行平台无关核心单测
dotnet test windows/src/Xmusic.Core.Tests/Xmusic.Core.Tests.csproj -c Release

# 3. 拉取 startips/xmusic-sdk 的 Windows DLL（并可选生成 UniFFI C# 绑定）
pwsh windows/scripts/fetch_sdk.ps1

# 4. 构建 WinUI 3 应用（x64）
dotnet build windows/src/Xmusic.App/Xmusic.App.csproj -c Release -r win-x64
```
