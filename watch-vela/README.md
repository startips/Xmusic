# Xmusic Watch (Xiaomi Vela · Step 0 Ping/Pong)

面向 **Redmi Watch 6（`432×514`，Xiaomi Vela 4.0 / HyperOS）** + **小米 14 Ultra** 的 Xmusic 手表端最小联调工程（Step 0），用于实机验证：

1. 当前手表固件能否侧载第三方 `.rpk`；
2. 手机端 Xmusic（通过 `:xms-wearable-lib` 绑定小米运动健康 `XMS_WEARABLE_SERVICE` / OronBox）与手表端 `@system.interconnect` 能否跑通 **手表发 `ping` → 手机自动回 `pong`（附带当前曲目名）** 以及 **手机发 `ping` → 手表自动回 `pong`（统计 RTT）**。

---

## 目录说明

- `src/manifest.json`：包名 `com.startips.xmusic`、`designWidth: 432`、声明 `system.interconnect` / `system.prompt` / `system.vibrator`。
- `src/pages/index/index.ux`：适配 Redmi Watch 6 方形大屏的 Step 0 联调界面。
- `scripts/export-sign.sh`：自动从 Xmusic Android 密钥库导出同证书 `certificate.pem` 与 `private.pem` 到 `sign/release/`（已加入 `.gitignore`，不会提交私钥）。

---

## 本地构建 `.rpk`

> **关键前提**：手表 `.rpk` 必须与手机端安装的 Xmusic APK 使用**完全相同的签名证书**，否则 `interconnect` 会报签名校验失败。

```bash
cd watch-vela
npm install

# 若手机安装的是 Release 版 Xmusic（使用 keystore.properties -> app/release.keystore）
npm run sign:release
npm run release

# 若手机安装的是 Debug 版 Xmusic（使用 app/debug.keystore）
npm run sign:debug
npm run release
```

构建产物位于 `watch-vela/dist/`（如 `com.startips.xmusic.release.*.rpk`）。

---

## 实机验证步骤（小米 14 Ultra + Redmi Watch 6）

### 1. 安装配套包
- **手机端（小米 14 Ultra）**：安装本分支构建的 Xmusic Release APK（与 `sign:release` 同证书），保持小米运动健康已配对连接 Redmi Watch 6。
- **手表端（Redmi Watch 6）**：将 `watch-vela/dist/*.rpk` 侧载安装到手表：
  - 途径 A：小米运动健康 App 的开发者调试入口（`我的 -> 关于 -> 调试 -> 第三方应用`）；
  - 途径 B：使用社区工具（如 **AstroBox** / 表盘自定义工具）将 `.rpk` 推送到手表。

### 2. 在手机端建立监听并授权
1. 打开手机端 Xmusic → **设置 → 通用与关于 → 小米手表互联调试（实验室）**；
2. 通道默认保持 `AUTO`（或手动切到 `小米运动健康` / `OronBox`）；
3. 点击 **「连接并监听」**：
   - 会自动探测已连接手表节点、检查 `RPK` 安装状态、检查/申请 `DEVICE_MANAGER` + `NOTIFY` 权限并注册 `MessageListener`；
   - 如果小米运动健康提示权限拒绝，请点击 **「申请权限」**，或到小米运动健康的第三方应用授权列表中放行 `com.startips.xmusic`。

### 3. 双向 Ping / Pong 测试
- **手表 → 手机**：在 Redmi Watch 6 上打开 **Xmusic** 快应用，点击 **「Ping 手机」**。
  - 若链路打通，手机日志会显示 `[RX] Watch PING #1` 与自动回包 `[TX] Auto PONG #1`，手表会短震并显示 `RX PONG #1 (xxxms)` 以及当前播放曲目名。
- **手机 → 手表**：在手机端联调页点击 **「发 Ping」**，手表会自动回复 `PONG`，手机界面实时显示 RTT 延迟。
