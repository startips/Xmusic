# Xmusic Watch (Xiaomi Vela · v0.2.0)

面向 **Redmi Watch 6（`432×514`，Xiaomi Vela 4.0 / HyperOS）** + **小米 14 Ultra** 的 Xmusic 手表端伴侣快应用，通过小米官方 `XMS_WEARABLE_SERVICE` / `@system.interconnect` 与手机端 Xmusic 实时双向互联。

## 已实现功能

### Step 0（已实机验证通过）
- 同证书签名 `.rpk` 侧载（AstroBox / 小米运动健康调试版）；
- 官方正式版小米运动健康 `XMS_WEARABLE_SERVICE` 证书校验（`fingerPrintVerify`）与双向 `Ping / Pong`（实测 RTT `114ms`）。

### Step 1（实时遥控 · 同步歌词 · 播放队列 · 自动连接）
- **播放控制主屏**：实时曲目名/歌手、封面主色动态主题色、本地 500ms 插值进度条（低蓝牙功耗）、播放/暂停、上一首/下一首、红心收藏、媒体音量 `−/+` 与百分比、播放模式循环切换（列表循环/随机/顺序/单曲）。
- **同步歌词页**：实时接收手机端当前句 + 上一句 + 下一句 + 翻译歌词，底部保留快捷切歌与收藏控制。
- **播放队列页**：按需拉取当前队列窗口（最多 15 首，点击任意曲目直接切歌），底部保留 Ping/Pong 链路诊断入口。
- **手机端启动自动连接**：在 Xmusic `设置 → 通用与关于 → 小米手表互联` 可开启「启动时自动连接手表」。

---

## 通信协议（JSON v1）

- **Phone → Watch**
  - `{"v":1,"type":"state","id","title","artist","album","playing","buf","pos","dur","fav","mode","vol","qIdx","qLen","accent","ts"}`
  - `{"v":1,"type":"lyric","id","idx","prev","cur","trans","next"}`
  - `{"v":1,"type":"queue","cur","total","items":[{"i":0,"t":"...","a":"..."}]}`
  - `{"v":1,"type":"ping"|"pong",...}`
- **Watch → Phone**
  - `{"v":1,"type":"cmd","cmd":"sync"|"toggle"|"prev"|"next"|"fav"|"mode"|"vol_up"|"vol_down"|"get_queue"|"play_index"|"seek","idx"?,"val"?}`
  - `{"v":1,"type":"ping"|"pong",...}`

---

## 本地构建 `.rpk`

> **关键前提**：手表 `.rpk` 必须与手机端安装的 Xmusic APK 使用**完全相同的签名证书**，否则 `interconnect` 的 `fingerPrintVerify` 会失败。

```bash
cd watch-vela
npm install

# Release 版（使用 keystore.properties -> app/release.keystore）
npm run sign:release
npm run release

# Debug 版（使用 app/debug.keystore）
npm run sign:debug
npm run release
```

构建产物位于 `watch-vela/dist/com.startips.xmusic.release.0.2.0.rpk`。
