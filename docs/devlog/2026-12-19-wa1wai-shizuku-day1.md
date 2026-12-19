# Sprint 1 Day 1 研发记录：Shizuku 底层接口与工具契约核验

- **日期**：2026-12-19
- **负责人**：`Wa1Wai`（Android 系统与 Shizuku 底层工程师）
- **任务与分支**：Issue #3，`docs/shizuku-protocol` → `dev`
- **交付文档**：`docs/05-接口与工具协议设计.md`

## 1. 今日完成内容

1. 在组长 V1.0 协议草稿基础上，对照 `IPrivilegedDaemon.aidl`、`PrivilegedChannel` 与 `BuiltinToolCatalog` 完成第一轮静态接口走查，明确主进程、特权守护进程与核心 JVM 模块的边界。
2. 补充 Shizuku `UserService` 的生命周期、UID 身份探针、命令超时与输出上限、屏幕互斥、高风险审批和全局急停约束。
3. 按当前工具目录核准五大领域共 **19 项**业务工具：文件与存储 5 项、权限治理 4 项、调试诊断 3 项、界面自动化 5 项、部署与命令 2 项。
4. 对齐文档和现有实现的参数名称：`file_delete(path)`、`pkg_download_install(apk_path)`、`ui_tap(x, y)`、`ui_input(text)`，并补充 `ERR_INVALID_ARGS`、`ERR_UI_DUMP_FAILED` 错误码。

## 2. Shizuku 通道实现顺序

1. 实现 `ShizukuUserService` 与 `ShizukuChannel`，使用 `daemon = true` 绑定并处理绑定超时、Binder 死亡、解绑和重连。
2. 首先打通 `probeIdentity()`，确认 UID 2000 / Sui UID 0 和 SELinux 上下文，再开放其他特权调用。
3. 实现受控命令执行与目录扫描，校验 100～60000 ms 超时范围、65536 字节默认输出上限和取消行为。
4. 接入控件树读取、点击、滑动、按键和剪贴板文本注入；所有屏幕操作复用 `UI_SCREEN` 资源锁。
5. 最后接入 APK 安装和配置原子写回，确保高风险操作只能通过 `SafetyGate` 审批后执行，并保留快照编号。

## 3. 自测与边界

- 静态核验 AIDL 方法、`PrivilegedChannel` 方法及五类工具清单，文档参数与当前核心实现一致。
- 本次仅修改 Markdown 文档，不改动 Kotlin、AIDL、Gradle 或 CI 配置。
- `:core:test` 已完成主代码与测试代码编译；本机仅有 Java 17，无法运行项目按 Java 21 编译的测试类，因此本地测试执行未完成。PR 将使用仓库 CI 配置的 Temurin JDK 21 继续回归。
- 尚未在真机执行 Shizuku 授权、常驻保活、HyperOS 安全调试或事件注入测试，不能据此宣称底层功能已验证通过。

## 4. 后续接力

- `Wa1Wai`：提交 `ShizukuUserService` / `ShizukuChannel` 实现，并补充真机绑定、超时、断连重连与模拟点击记录。
- `mengchuya111`：依据高危审批和敏感界面交还约束实现前台确认卡与后台非打扰审批。
- `Carmi-mi`：接收工具执行结果中的 `snapshot_id`，实现 Room 审计快照与回滚记录。
- `pipi-shilaimu`：基于 `MockShizukuChannel` 补充 Binder 未就绪、命令超时、注入拒绝、急停与敏感界面用例。
