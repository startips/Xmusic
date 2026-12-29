<p align="center"><a href="https://github.com/startips/Xmusic"><img width="140" src="./doc/images/xmusic-logo.png" alt="Xmusic logo"></a></p>

<h1 align="center">Xmusic</h1>

<p align="center">
  <a href="https://github.com/startips/Xmusic/releases"><img src="https://img.shields.io/github/release/startips/Xmusic" alt="Release version"></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Android-100%25%20Kotlin%20%2B%20Compose-7F52FF?logo=kotlin&logoColor=white" alt="100% Kotlin + Jetpack Compose"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <a href="https://github.com/startips/Xmusic/blob/dev/LICENSE"><img src="https://img.shields.io/github/license/startips/Xmusic" alt="License"></a>
</p>

<p align="center">一个基于 100% Kotlin 与 Jetpack Compose（Material 3 Expressive）原生重构的 Android 音乐播放器</p>

---

## 架构与设计亮点

- **纯原生 Kotlin + Compose + Rust 跨平台音源底座**：彻底移除 React Native / Node.js 运行时，全量采用 **Kotlin `2.2` + Jetpack Compose（Material 3 Expressive）** 构建界面与播放内核；音源与自定义源运行时由独立 Rust 仓库 [startips/xmusic-sdk](https://github.com/startips/xmusic-sdk) 提供（16 KB 页对齐），配合 Baseline Profile 与 R8 代码/资源压缩，单 `arm64-v8a` 安装包约 **9.3 MB**，启动轻快、内存占用低。
- **Material 3 Expressive 流体视觉**：支持专辑封面动态取色、多套预设与自定义主题色；Android 13+ 采用单 Pass **AGSL `RuntimeShader`** 渲染流体渐变背景；播放页内置融合式进度条实时频谱特效（波浪 / 柱状 / 点阵）与氛围光晕，自适应竖屏底栏与横屏侧边栏/双栏布局。
- **克制且顺手的交互设计**：设置与菜单保持分组清晰、操作克制，兼顾低学习成本与高频操作流畅度，并针对手势返回与多机型屏幕密度做了细致打磨。

---

## 核心功能

- **Media3 播放内核与零 GC 浮点 DSP 音效**
  - 基于 AndroidX Media3 `ExoPlayer` + `OkHttpDataSource` 共享连接池，支持无缝播放队列、边听边存与下一曲预加载。
  - 音频线程内置 5 段参量均衡器、低音增强、响度增强与防削波限幅器，支持 ReplayGain / AGC 音量均衡、自定义方案及分设备（外放 / 有线 / 蓝牙）自动记忆。
  - 支持柔和淡入淡出、切歌平滑过渡与免录音权限的实时音频频谱。
- **多音源聚合、WASM 热更新与自定义源沙箱**
  - 集成独立 Rust SDK（`startips/xmusic-sdk`），在设备本地直连完成五大平台聚合搜索、歌单广场、排行榜、歌曲评论、跨源匹配与逐字歌词解密；音源插件运行于零 JIT `wasmi` 沙箱，支持 Ed25519 验签热更新与异常自动回滚。
  - 内置零 JIT `QuickJS-NG` 多脚本并发池，支持在线链接、剪贴板与本地脚本导入多个自定义音源并按优先级自动切换（失败或音质不达标时优先切备用音源保原曲、再跨平台换源，内置健康度熔断冷却与拉流异常自动续播），配合宿主 OkHttp 提供 SSRF 防护与 16 MB 响应上限保护。
- **曲库管理与数据自主**
  - 基于 SQLite WAL 存储引擎，支持自建歌单、拖拽排序、批量多选、专属「稍后播放」队列、曲目下载、本地音频扫描与标签编辑。
  - 支持逐字歌词、金句歌词海报、听歌足迹 Top 20 报表及 5 MB 本地运行日志管理。
  - 支持本地 JSON 备份导入/导出、WebDAV 云端快照备份，以及内置 **Xmusic Cloud Sync** 多设备实时云同步。
- **系统生态与主题细节**
  - 适配浅色 / 深色 / 跟随系统主题及简体中文 / English 实时切换。
  - 支持 Material You 桌面微件、媒体通知栏与小米澎湃 OS 超级岛封面及快捷控播。
  - 内置稳定版 / 开发版双更新通道，采用独立包名 `com.startips.xmusic`。

---

## 下载与环境要求

- **系统要求**：Android 8.0 及以上（`minSdk = 26`，`targetSdk = 35`，`compileSdk = 36`）；同仓库亦包含纯原生 SwiftUI / Metal / CoreAudio **macOS 客户端**（[macos/README.md](./macos/README.md)，macOS 14+ Apple Silicon）。
- **安装包架构**：仅构建 `arm64-v8a` 精简安装包（约 **9.3 MB**，适用于现代 64 位 Android 设备）。
- **相关链接**：[GitHub Releases](https://github.com/startips/Xmusic/releases) · [更新日志](./CHANGELOG.md) · [问题反馈](https://github.com/startips/Xmusic/issues)

---

## 本地构建（纯 Gradle）

核心技术栈：Kotlin `2.2`（JVM 17）+ Jetpack Compose M3E + AndroidX Media3 `ExoPlayer 1.8` + Coil 3 + OkHttp 4 + Rust `xmusic-sdk`（`wasmi` + `QuickJS-NG`）+ SQLite WAL + AGSL `RuntimeShader`。无需安装 Node.js 或 npm。

```bash
# 运行全部单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK（须通过 keystore.properties 或环境变量提供发布签名，缺失时快速失败）
./gradlew assembleRelease
```

如需多设备实时同步歌单、听歌统计、设置与 EQ 方案，可使用本仓库内置的轻量自建服务端 [Xmusic Cloud Sync](./sync-server/README.md)（Go + SQLite + Docker 一键部署，支持三方无冲突合并、多设备听歌统计汇总、Web 管理台与历史快照回滚）。

---

## 开源协议与免责声明

本项目基于 [Apache License 2.0](./LICENSE) 开源协议发行；使用本项目即代表你阅读并接受以下补充说明。

<details>
<summary>展开查看完整免责与版权说明（使用即视为同意）</summary>

1. **数据来源**：本项目展示的在线搜索、歌单、排行榜与评论信息均来自各公开接口；在线音频播放地址由用户自行在设置中导入的第三方“自定义源”脚本解析返回，本项目本身不存储、不提供任何受版权保护的音频文件，也不对外部链接的准确性或可用性负责。
2. **版权保护**：使用过程中在本地缓存或下载的音频与封面数据，其版权归原权利人所有。请尊重版权、支持正版，并在 **24 小时内** 清除测试产生的版权数据。
3. **非商业与合规使用**：本项目完全免费且开源，仅用于 Android 音频引擎、Jetpack Compose 与客户端架构技术学习交流，不接受任何商业合作或捐赠。**禁止在违反当地法律法规的情况下使用本项目**，因不当使用引发的一切后果由使用者自行承担。
4. **免责条款**：在适用法律允许的最大范围内，本项目不对因使用或无法使用本软件所产生的任何直接或间接损失承担责任。

</details>

---

## 致谢

Xmusic v4 已全面以原生 Kotlin 与 Jetpack Compose 重写，特此感谢 **lyswhut** 的开源项目 [lx-music-mobile](https://github.com/lyswhut/lx-music-mobile) 在项目早期提供的设计灵感以及自定义音源 / 同步协议生态兼容性。
