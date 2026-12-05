<p align="center"><a href="https://github.com/startips/Xmusic"><img width="140" src="./doc/images/xmusic-logo.png" alt="Xmusic logo"></a></p>

<h1 align="center">Xmusic</h1>

<p align="center">
  <a href="https://github.com/startips/Xmusic/releases"><img src="https://img.shields.io/github/release/startips/Xmusic" alt="Release version"></a>
  <a href="https://kotlinlang.org/"><img src="https://img.shields.io/badge/Android-100%25%20Kotlin-7F52FF?logo=kotlin&logoColor=white" alt="Android 100% Kotlin"></a>
  <a href="https://github.com/startips/Xmusic/blob/master/LICENSE"><img src="https://img.shields.io/github/license/startips/Xmusic" alt="License"></a>
</p>

<p align="center">一个采用 Material 3 Expressive 流体视觉与全量 Kotlin 原生音频 / 存储引擎重构的 Android 音乐播放器</p>

---

## 整体设计

- **视觉与交互设计**：以 Material 3 Expressive 流体视觉为核心，优先保障开启应用时的视觉渲染表现与动效质感（2 秒破水而出冷启动动效、专辑封面流转主题色、Android 13+ 单 Pass AGSL `RuntimeShader` 流体渐变背景、波浪进度条与点阵 / 胶囊 / 光晕实时音频频谱）；在交互上坚持克制极简原则，将设置项收敛为 4 大对齐分组（`常规` / `播放与音效` / `同步与缓存` / `更新关于`），并精简歌单菜单、缓存上限（整数 `GB`）、播放倍速（4 档刻度）与淡入淡出开关，兼顾高颜值与低负担。
- **分层架构设计**：上层采用 React Native `0.73`（TypeScript + Hermes）承载跨页面交互与中英双语（`zh_cn` / `en_us`）界面；底层以 100% Kotlin 协程原生底座重构三大核心引擎——**Media3 `ExoPlayer` + 零 GC 浮点 DSP 音效管线**、**SQLite WAL 关系型歌单存储引擎**、**OkHttp 统一共享网络层**，结合 R8 资源压缩与纯 `arm64-v8a` 构建（约 9.6 MB），在流畅渲染、精简体积与本地 / WebDAV 数据自主权之间取得平衡。

---

## 核心特性

- **100% Kotlin 原生底座与 Media3 播放引擎**：原生层全面迁移至 Kotlin 协程，内置基于 `ExoPlayer 1.8.0` 的无缝播放内核，支持 Gapless 队列、全曲后台缓存（`SimpleCache`）、下一曲预加载及 `targetSdk 35`。
- **零 GC 浮点 DSP 与高级音效引擎**：音频线程内置 5 段参量均衡器、低音增强、响度增益与真包络限幅器（Stereo-Linked Peak-Hold / 平滑 Release），支持内嵌 ReplayGain / R128 标签 + 自适应 RMS AGC 音量均衡，支持命名自定义方案保存、分设备（外放/有线/蓝牙）自动记忆及免录音权限的实时 PCM 频谱。
- **Material 3 Expressive 流体视觉（AGSL 高刷渲染）**：内置 6 套动态种子色与专辑封面流转主题色；Android 13+ 采用单 Pass AGSL `RuntimeShader` 渲染高刷流体网格背景，搭配波浪进度条、点阵 / 胶囊 / 光晕实时音频频谱、2 秒破水而出冷启动动效与共享元素弧线转场。
- **极致精简与云端/本地完备体验**：设置页收敛为 4 大对齐分组（`常规` / `播放与音效` / `同步与缓存` / `更新关于`），缓存上限简化为单一整数 `GB`（默认 `1 GB`）、播放倍速支持 `0.5x / 1x / 1.5x / 2x` 四档刻度、淡入淡出为一键 2s 开关；精简歌单操作与勾选框多选菜单，支持歌单内搜索直达与一键 URL / 剪贴板导入自定义源；支持逐字卡拉 OK 歌词与「歌词金句海报」、纯本机听歌足迹与分享海报，以及全量备份 / WebDAV 云同步（含歌单、设置、足迹与自定义 EQ 方案）。
- **SQLite WAL 极速存储与共享网络层**：自研关系型歌单引擎支持 O(k) 增量读写、索引化歌单检索与 `musicId` 精准断点续播；Media3 播放（`media3-datasource-okhttp` + 过期链接快速失败策略）、QuickJS 沙箱、下载器与 Glide 共用连接池。
- **系统生态与双更新通道**：适配日/夜模式及 Android 12+ Material You 莫奈取色 4×1 / 4×2 桌面微件、Android 14+ 预测性返回手势、小米澎湃 OS 超级岛与锁屏红心收藏；支持稳定版 / 开发版更新通道按需切换；独立包名 `com.startips.xmusic`，可与原版应用共存。

---

## 下载与支持

- **系统要求**：Android 5.0 及以上（`minSdkVersion = 21`，`targetSdkVersion = 35`），专注于 Android 平台，暂无 iOS 或 HarmonyOS NEXT 计划。
- **架构选择**：启用 R8 资源压缩并仅构建 `arm64-v8a` 精简安装包（约 9.6 MB，适用于现代 64 位 Android 设备）。
- **相关链接**：[GitHub Releases](https://github.com/startips/Xmusic/releases) · [更新日志](./CHANGELOG.md) · [问题反馈](https://github.com/startips/Xmusic/issues) · [原版常见问题](https://lyswhut.github.io/lx-music-doc/mobile/faq)

---

## 本地构建

技术栈：React Native `0.73`（Hermes / TypeScript）+ Kotlin `1.9`（JVM 17）+ AndroidX Media3（`ExoPlayer` / `OkHttpDataSource`）+ AGSL `RuntimeShader` + OkHttp + Glide + SQLite WAL。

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
