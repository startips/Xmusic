<p align="center"><a href="https://github.com/startips/Xmusic"><img width="140" src="./doc/images/xmusic-logo.png" alt="Xmusic logo"></a></p>

<h1 align="center">Xmusic</h1>

<p align="center">
  <a href="https://github.com/startips/Xmusic/releases"><img src="https://img.shields.io/github/release/startips/Xmusic" alt="Release version"></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Android-100%25%20Kotlin-7F52FF?logo=kotlin&logoColor=white" alt="Android 100% Kotlin"></a>
  <a href="https://github.com/startips/Xmusic/blob/master/LICENSE"><img src="https://img.shields.io/github/license/startips/Xmusic" alt="License"></a>
</p>

<p align="center">一个采用 Material 3 Expressive 流体视觉与全量 Kotlin 原生音频 / 存储引擎重构的 Android 音乐播放器</p>

---

## 核心特性

- **100% Kotlin 原生底座与 Media3 播放引擎**：原生层全面迁移至 Kotlin 协程，内置基于 `ExoPlayer 1.8.0` 的无缝播放内核，支持 Gapless 队列、全曲后台缓存（`SimpleCache`）、下一曲预加载及 `targetSdk 35`。
- **零 GC 浮点 DSP 与实时 PCM 频谱**：音频线程内置 5 段参量均衡器、低音增强与启停柔和包络，并配备免录音权限的实时 PCM 频谱及节拍氛围光晕。
- **Material 3 Expressive 流体视觉**：内置 6 套动态种子色与专辑封面流转主题色，提供 120Hz 流体网格背景、波浪进度条、声波流体冷启动动画与共享元素弧线转场。
- **解码诊断与逐字歌词体验**：播放页支持音质与实时解码信息展示，支持逐字卡拉 OK 歌词、四阶景深呼吸缩放及多行「歌词金句海报」生成分享。
- **SQLite WAL 极速存储与本地足迹**：自研关系型歌单引擎支持增量读写与旧版数据无损迁移；内置纯本机隐私听歌足迹与「常听 Top 50」智能歌单同步。
- **系统生态与双更新通道**：适配小米澎湃 OS 超级岛、锁屏红心收藏与 4×1 / 4×2 桌面微件；支持稳定版 / 开发版更新通道按需切换；独立包名 `com.startips.xmusic`，可与原版应用共存。

---

## 下载与支持

- **系统要求**：Android 5.0 及以上（`minSdkVersion = 21`，`targetSdkVersion = 35`），专注于 Android 平台，暂无 iOS 或 HarmonyOS NEXT 计划。
- **架构选择**：`arm64-v8a`（现代 64 位设备推荐）/ `armeabi-v7a`（老旧 32 位设备）/ `universal`（全架构通用包）。
- **相关链接**：[GitHub Releases](https://github.com/startips/Xmusic/releases) · [更新日志](./CHANGELOG.md) · [问题反馈](https://github.com/startips/Xmusic/issues) · [原版常见问题](https://lyswhut.github.io/lx-music-doc/mobile/faq)

---

## 本地构建

技术栈：React Native `0.73`（Hermes / TypeScript）+ Kotlin `1.9`（JVM 17）+ AndroidX Media3 + Glide + SQLite WAL。

```bash
# 安装依赖（自动执行 dependencies-patch.js）
npm ci

# 代码规范、类型与原生单元测试
npm run lint
npx tsc --noEmit
cd android && ./gradlew testDebugUnitTest

# 构建 APK（Release 需提前配置签名参数）
cd android && ./gradlew assembleDebug
cd android && ./gradlew assembleRelease
```

如需多端同步本地歌单，可自行部署上游独立的 [lx-music-sync-server](https://github.com/lyswhut/lx-music-sync-server#readme)。

---

## 项目协议

本项目基于 [Apache License 2.0](./LICENSE) 开源协议发行，延续原项目对 Apache License 2.0 的补充协议条款；使用本项目即代表你接受本协议。

<details>
<summary>展开查看完整项目补充协议（使用即视为同意）</summary>

*词语约定：本协议中的“本项目”指 Xmusic 及其上游项目 LX Music（洛雪音乐）移动版；“使用者”指签署本协议的使用者；“官方音乐平台”指对本项目内置的包括酷我、酷狗、咪咕等音乐源的官方平台统称；“版权数据”指包括但不限于图像、音频、名字等在内的他人拥有所属版权的数据。*

### 一、数据来源

1.1 本项目的各官方平台在线数据来源原理是从其公开服务器中拉取数据（与未登录状态在官方平台 APP 获取的数据相同），经过对数据简单地筛选与合并后进行展示，因此本项目不对数据的合法性、准确性负责。

1.2 本项目本身没有获取某个音频数据的能力，本项目使用的在线音频数据来源来自软件设置内“自定义源”设置所选择的“源”返回的在线链接。例如播放某首歌，本项目所做的只是将希望播放的歌曲名、艺术家等信息传递给“源”，若“源”返回了一个链接，则本项目将认为这就是该歌曲的音频数据而进行使用，至于这是不是正确的音频数据本项目无法校验其准确性，所以使用本项目的过程中可能会出现希望播放的音频与实际播放的音频不对应或者无法播放的问题。

1.3 本项目的非官方平台数据（例如“我的列表”内列表）来自使用者本地系统或者使用者连接的同步服务，本项目不对这些数据的合法性、准确性负责。

### 二、版权数据

2.1 使用本项目的过程中可能会产生版权数据。对于这些版权数据，本项目不拥有它们的所有权。为了避免侵权，使用者务必在 **24 小时内** 清除使用本项目的过程中所产生的版权数据。

### 三、音乐平台别名

3.1 本项目内的官方音乐平台别名为本项目内对官方音乐平台的一个称呼，不包含恶意。如果官方音乐平台觉得不妥，可联系本项目更改或移除。

### 四、资源使用

4.1 本项目内使用的部分包括但不限于字体、图片等资源来源于互联网。如果出现侵权可联系本项目移除。

### 五、免责声明

5.1 由于使用本项目产生的包括由于本协议或由于使用或无法使用本项目而引起的任何性质的任何直接、间接、特殊、偶然或结果性损害（包括但不限于因商誉损失、停工、计算机故障或故障引起的损害赔偿，或任何及所有其他商业损害或损失）由使用者负责。

### 六、使用限制

6.1 本项目完全免费，且开源发布于 GitHub 面向全世界人用作对技术的学习交流。本项目不对项目内的技术可能存在违反当地法律法规的行为作保证。

6.2 **禁止在违反当地法律法规的情况下使用本项目。** 对于使用者在明知或不知当地法律法规不允许的情况下使用本项目所造成的任何违法违规行为由使用者承担，本项目不承担由此造成的任何直接、间接、特殊、偶然或结果性责任。

### 七、版权保护

7.1 音乐平台不易，请尊重版权，支持正版。

### 八、非商业性质

8.1 本项目仅用于对技术可行性的探索及研究，不接受任何商业（包括但不限于广告等）合作及捐赠。

### 九、接受协议

9.1 若你使用了本项目，即代表你接受本协议。

</details>

---

## 致谢

本项目基于 **lyswhut** 开发的开源项目二次重构而来，感谢原作者的长期维护：

- [LX Music 移动版](https://github.com/lyswhut/lx-music-mobile) · [LX Music Desktop](https://github.com/lyswhut/lx-music-desktop)
- 原项目声明：<https://github.com/lyswhut/lx-music-desktop/issues/1912>（协议疑问联系 `lyswhut+qq.com`，`+` 替换为 `@`）
