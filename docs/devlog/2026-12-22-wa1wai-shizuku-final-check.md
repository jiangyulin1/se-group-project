# Sprint 3 终版核验：Shizuku 通道、悬浮窗豁免与 Android 16 适配

- **日期**：2026-12-22
- **负责人**：`Wa1Wai`
- **分支**：`docs/shizuku-v1-verify` → `dev`
- **核验性质**：基于 `dev` 已合入代码、测试文档与真机验收记录的静态复核；本次没有重新连接 Xiaomi 15。

## 1. 核验结论

| 核验项 | `dev` 中的实现或证据 | 结论 |
| --- | --- | --- |
| UID 2000 常驻守护 | `ShizukuChannel.ensureDaemonBound()` 使用 `daemon(true)`；`ShizukuUserService` 通过 `Process.myUid()` 返回实际身份 | 通道具备常驻绑定与身份探针；既有真机记录见 `docs/07-测试计划与白盒黑盒用例.md` |
| 悬浮窗权限自举 | `bootstrapKeepAlive()` 依次放行电池白名单、`RUN_IN_BACKGROUND`、`RUN_ANY_IN_BACKGROUND` 与 `SYSTEM_ALERT_WINDOW` | 已与 Manifest 中 `SYSTEM_ALERT_WINDOW` 声明和四态悬浮接管条用途对齐 |
| 四态悬浮接管条 | 提交 `20e154c` 引入 `UiAutomationOverlay` 及暂停门闩；后续验收记录提交 `e1e3a21` | 代码、测试文档和演示材料口径一致 |
| Android 16 中文输入 | 提交 `c2cd647` 将输入改为原生 `ClipboardManager` + `KEYCODE_PASTE`；`ShizukuChannel.injectInput()` 保留守护端回退 | 已避免依赖 Android 16 缺失的 `cmd clipboard`；既有真机记录已归档 |
| Android 16 / HyperOS 3.0 | 提交 `3d7553c`、`e1e3a21` 及 README 的 Xiaomi 15 验收基线 | 仓库存在完整记录；本日志不声明 Wa1Wai 在 2026-12-22 重新执行真机测试 |

## 2. 本次文档改动

1. 为 `bootstrapKeepAlive()` 补充 KDoc，明确 `SYSTEM_ALERT_WINDOW` 用于四态悬浮接管条，而不是普通后台保活权限。
2. 将 UID 2000、悬浮窗、中文剪贴板和 Android 16 适配的代码、提交与测试文档对应关系集中记录，便于答辩时说明实现来源和验证边界。

## 3. 验证边界

- 本次不改变命令、状态机、AIDL、权限申请或输入注入行为。
- 未新增设备日志、录屏或截图，因此不能作为新的真机测试证据。
- 若目标设备或 HyperOS 版本变化，应重新核验 `cmd appops set <pkg> SYSTEM_ALERT_WINDOW allow` 的实际效果，以及悬浮条显示、暂停、接管和停止链路。

## 4. 后续建议

1. 在最终发行设备上保存 `probeIdentity()`、`cmd appops get <pkg> SYSTEM_ALERT_WINDOW` 和四态悬浮条录屏，作为版本发布证据。
2. 将真机记录与本静态核验分开归档，避免把历史验收结果误写成本次新增测试。
