# Xmusic for macOS

面向 macOS（Apple Silicon，macOS 26 Tahoe+）的 **100% 纯原生 Swift / SwiftUI Liquid Glass / Metal / CoreAudio** Xmusic 客户端，集成统一 Rust 跨平台音源底座 [startips/xmusic-sdk](https://github.com/startips/xmusic-sdk)（`wasmi` + `QuickJS-NG`），并与 Android 端共享 [Xmusic Cloud Sync](../sync-server/README.md) 云同步服务及自定义音源协议。

---

## 核心文档

- **[视觉与交互设计规范（DESIGN.md）](./DESIGN.md)**：面向 macOS 原生审美的界面体系（原生通透材质 + 多列高效曲库 + `⌘K` 命令面板 + Metal 沉浸流光 + 菜单栏与桌面悬浮歌词）。
- **[系统架构与实施方案（ARCHITECTURE.md）](./ARCHITECTURE.md)**：`XmusicCore` 纯 Swift 核心包与 `XmusicMac` 宿主分层、CoreAudio/AVAudioEngine DSP、Rust `xmusic-sdk` 桥接与 DNS 级 SSRF 防护、跨端同步契约、测试与发版流水线。

---

## 目录说明

| 路径 | 职责 |
| :--- | :--- |
| `Packages/XmusicCore/` | 平台无关纯 Swift 核心库（`xmusic-sdk` 桥接、多脚本并发池与自动切换/音质升级/熔断、跨源匹配、自定义源宿主代理、私人电台、SQLite 存储、Keychain + 云同步客户端、DSP/色彩引擎与单元测试），预留未来 iOS 端复用 |
| `App/Sources/` | macOS 原生界面（SwiftUI + AppKit）、Metal 着色器、CoreAudio 播放实现与系统集成 |
| `App/Resources/` | `Localizable.xcstrings`（简体中文 / English）、`Info.plist` / Entitlements 与应用图标 |
| `App/UITests/` | XCUITest 多窗口尺寸 / 双语 / 亮暗色自动截屏回归测试 |
| `Scripts/` | 本地构建、双语校验（`check_l10n.py`）、DMG 打包（`package_dmg.sh`）与 Sparkle Appcast 生成/公钥派生脚本 |

---

## 开发与测试约定

- **本地开发**：推荐使用本地 Mac（Xcode + `xcodegen`），通过 `macos/project.yml` 生成工程，不直接提交 `.xcodeproj`。
- **云端 CI**：使用 GitHub Actions（`macos-26` + Xcode 26 SDK）自动执行 `swift test`、双语 Key 一致性校验、`update_appcast.py` 单测、`xcodebuild build` 与 `.dmg` 打包发布（通过 `paths` 与 Android 构建严格双向隔离）。
- **Sparkle 自动更新**：在仓库 Secrets 中配置 `SPARKLE_ED_PRIVATE_KEY`（32 字节 Ed25519 私钥 Base64，可用 Sparkle 的 `generate_keys -x` 导出）后，CI 会自动派生公钥嵌入 `Info.plist`、为 DMG 生成 EdDSA 签名并更新 `macos-appcast` 预发布中的 `appcast.xml`（同时维护 `stable` 与 `dev` 双通道）。
