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

- **纯原生 Kotlin + Compose 架构**：彻底移除 React Native / Node.js 运行时，全量采用 **Kotlin `2.2` + Jetpack Compose（Material 3 Expressive）** 构建界面与业务逻辑；配合 Baseline Profile（`profileinstaller`）与 R8 代码/资源压缩，单 `arm64-v8a` 安装包体积仅约 **4.9 MB**，冷启动更轻快、内存占用更低。
- **Material 3 Expressive 流体视觉**：支持专辑封面动态取色、6 套预设种子色与自定义 `#HEX` 主题色；Android 13+ 采用单 Pass **AGSL `RuntimeShader`** 渲染高刷流体渐变背景；播放详情页内置融合式进度条实时频谱特效（波浪 / 柱状 / 点阵）与氛围光晕，支持 2 秒冷启动动效及竖屏/横屏自适应导航（`NavigationBar` ↔ `NavigationRail` + 横屏双栏播放页）。
- **克制且高效的交互体验**：设置页精简为清晰的分组卡片，音频缓存上限采用整数 `GB` 自定义输入（默认 `1 GB`，`0 GB = 关闭`），切歌淡入淡出简化为默认 `2s` 一键开关；竖屏歌词页支持系统返回/边缘侧滑先回到封面页，再次返回再回到主页。

---

## 核心功能

- **Media3 播放内核与零 GC 浮点 DSP 音效**
  - 基于 AndroidX Media3 `ExoPlayer 1.8.0` + `OkHttpDataSource` 共享连接池，支持 Gapless 无缝队列、`SimpleCache` 边听边存与下一曲预加载。
  - 音频线程内置 5 段参量均衡器、低音增强、响度增强与真包络限幅器（Stereo-Linked Peak-Hold），支持内嵌 ReplayGain / R128 标签与自适应 RMS AGC 音量均衡、自定义方案保存及分设备（外放 / 有线 / 蓝牙）自动记忆。
  - 支持 200ms 柔和淡入淡出暂停、2s 切歌淡入淡出与免录音权限的实时 PCM 频谱渲染。
- **多音源聚合与自定义源沙箱**
  - 原生 Kotlin 实现多音源聚合搜索、歌单广场、排行榜、歌曲评论与逐字歌词解析。
  - 内置 QuickJS 沙箱引擎，支持在线链接、剪贴板自动识别与本地 `.js` 文件导入自定义音源，并按名称/作者自动去重更新。
- **曲库管理与数据自主**
  - 基于 SQLite WAL 关系型存储引擎，支持自建歌单、批量多选/排序、曲目下载、本地音频扫描与标签编辑。
  - 支持逐字歌词、金句歌词海报生成、纯本机听歌统计报表与分享海报。
  - 支持本地 JSON 完整备份导入/导出、WebDAV 云同步备份（支持后台定时自动备份）以及远端同步服务。
- **系统生态与多端细节**
  - 完整适配浅色 / 深色 / 跟随系统主题与简体中文 / English 实时切换。
  - 支持 4×1 / 4×2 Material You 莫奈取色桌面微件、媒体通知栏与小米澎湃 OS 超级岛封面显示及快捷控播（左侧播放模式、右侧红心收藏）。
  - 内置稳定版 / 开发版双更新通道；采用独立包名 `com.startips.xmusic`。

---

## 下载与环境要求

- **系统要求**：Android 8.0 及以上（`minSdk = 26`，`targetSdk = 35`，`compileSdk = 36`），专注于 Android 平台。
- **安装包架构**：仅构建 `arm64-v8a` 精简安装包（约 **4.9 MB**，适用于现代 64 位 Android 设备）。
- **相关链接**：[GitHub Releases](https://github.com/startips/Xmusic/releases) · [更新日志](./CHANGELOG.md) · [问题反馈](https://github.com/startips/Xmusic/issues)

---

## 本地构建（纯 Gradle）

核心技术栈：Kotlin `2.2`（JVM 17）+ Jetpack Compose M3E + AndroidX Media3 `ExoPlayer 1.8` + Coil 3 + Glide + OkHttp 4 + QuickJS + SQLite WAL + AGSL `RuntimeShader`。无需安装 Node.js 或 npm。

```bash
# 运行全部单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK（需提前配置签名参数 keystore.properties 或环境变量）
./gradlew assembleRelease
```

如需多端同步本地歌单，可兼容独立部署的 [lx-music-sync-server](https://github.com/lyswhut/lx-music-sync-server#readme)。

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
