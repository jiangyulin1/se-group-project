# Sprint 1 研发记录：Shizuku 常驻守护进程与系统保活自举实现

- **日期**：2026-12-19
- **所属模块**：Android 系统与 Shizuku 底层（对应分工 `Wa1Wai`，Issue `#3` 延伸代码实现）
- **分支**：`feat/shizuku-daemon` → `dev`

## 1. 实现内容

1. **`ShizukuUserService`（`IPrivilegedDaemon.Stub`）**：实现运行在 Shizuku 特权进程（`daemon = true`）中的完整后端能力，包括：
   - 身份探针（`probeIdentity`）与带超时、输出字节上限及进程句柄跟踪的 `execCommandJson`；
   - 穿透 `/sdcard/Android/data` 分区存储的原生目录遍历（`listDirectoryJson`）；
   - 基于 `uiautomator dump` 与 XML 解析的纯 Shizuku 读屏（自动将 `password="true"` 控件脱敏为 `••••` 并标记支付/密码敏感页面）；
   - `injectTap`、`injectSwipe`、`injectKeyEvent`、`injectTextViaClipboard` 输入注入（检测 HyperOS `INJECT_EVENTS` 拒绝并输出专用错误码）；
   - `installApkJson` 静默授权安装、`writeFileWithBackupJson` 自动 `.bak` 备份原子写回与 `abortActiveOperations` 进程强杀急停。
2. **`ShizukuChannel`（`PrivilegedChannel` 实现）**：参考 `dsh-go` 的 Binder 生命周期监听与超时绑定机制，改造为常驻守护模式（`.daemon(true)`），并新增 `bootstrapKeepAlive()` 实现电池优化白名单与 `RUN_ANY_IN_BACKGROUND` 系统豁免自举。
3. **接入 `AppContainer`**：将宿主默认特权通道由占位符切换为真实 `ShizukuChannel`。
