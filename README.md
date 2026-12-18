# ds-on-andr

《软件工程》课程期末大作业项目：**运行于 Android 终端本地的 Shizuku 系统运维与多智能体调试平台**。

`ds-on-andr` 将传统桌面端基于数据线与 ADB 命令行的设备调试能力迁移至移动端本地，依托 **Shizuku（UID 2000 / Sui UID 0）常驻守护进程**、**多会话并发运行时**与**父子智能体协同调度引擎**，实现目录存储管理（含 `/sdcard/Android/data`）、应用权限与 `AppOps` 审计回滚、`logcat` 崩溃诊断、纯 Shizuku 界面模拟点击自动化，以及应用包部署安装与配置文件差异化改写。

---

## 系统核心架构特性

1. **端侧纯原生面向对象架构**：基于 Kotlin、Jetpack Compose、Room（SQLite）与 Shizuku SDK 构建，脱离重型 Linux/Node 容器，单 APK 体积轻量且冷启动迅速。
2. **多会话并发与父子智能体协作**：支持多条独立运维会话在后台并发推进；主控协调智能体（`CoordinatorAgent`）按任务域派生专用子智能体（存储剖析、权限审计、日志诊断、界面导航、包部署改写），并通过设备资源仲裁器保证物理屏幕焦点与同包名写操作的互斥安全。
3. **Shizuku 常驻守护与系统策略豁免**：通过 `daemon = true` 模式的 Shizuku `UserService` 独立进程配合 `AgentHostService` 前台服务及系统后台运行白名单授权，保障长耗时任务在 HyperOS 等强管控系统下的持续稳定运行。
4. **`@` 设备实体引用与 `/` 技能按需加载**：输入区通过 `@` 挂载本机应用与目录前置上下文，通过 `/` 或意图路由动态加载模块化 `SKILL.md` 规范，结合上下文窗口裁剪与工具决策缓存提升推理精度。
5. **三级安全门控与快照回滚**：只读探针自动放行，可逆变更记录变更前快照至 Room 数据库以支持一键回滚，删除、卸载及配置文件写回操作强制展示结构化参数与 Diff 预览确认。

---

## 开发文档索引

| 文档 | 内容范围 |
| --- | --- |
| [01-需求分析与用户故事](docs/01-需求分析与用户故事.md) | 研究背景、UML 用例图、11 项结构化用户故事及非功能性指标 |
| [02-产品功能与界面设计](docs/02-产品功能与界面设计.md) | DeepSeek 极简设计语言规范、抽屉与双配置窗、`@`/`/` 交互、后台审批与子智能体面板 |
| [03-系统架构与UML建模](docs/03-系统架构与UML建模.md) | 分层面向对象架构、核心类图、多会话与子智能体协同顺序图、包归属划分 |
| [04-数据库设计](docs/04-数据库设计.md) | Room (SQLite) 概念模型 E-R、逻辑模型、6 张核心物理表结构与索引约束 |
| [05-接口与工具协议设计](docs/05-接口与工具协议设计.md) | OpenAI 兼容流式 API 规范、Shizuku UserService AIDL 协议与结构化工具契约 |
| [06-智能体设计专章](docs/06-智能体设计专章.md) | 第 16 章专章：感知-决策-执行闭环、4 层上下文与 Skill 路由、资源仲裁、缓存与伦理风险 |
| [07-测试计划与白盒黑盒用例](docs/07-测试计划与白盒黑盒用例.md) | 白盒流图与环形复杂度、黑盒等价类用例、MockShizukuAgent 决策正确性验证 |
| [08-敏捷开发记录与团队分工](docs/08-敏捷开发记录与团队分工.md) | 5 人团队分工及贡献比表（单列智能体模块）、三轮 Sprint 开发记录与里程碑计划 |
| [CONTRIBUTING](docs/CONTRIBUTING.md) | GitHub 分支模型、Commit 规范、Pull Request 评审清单与版本标签约定 |

---

## 工程目录规划

```text
ds-on-andr/
├── app/
│   └── src/
│       ├── main/kotlin/io/github/jiangyulin1/dsonandr/
│       │   ├── agent/           # AgentRuntimeCoordinator、CoordinatorAgent、SubAgent、ContextAssembler、SkillLoader
│       │   ├── tools/           # FileTool、AppPermTool、DebugTool、UiActionTool、PackageOpsTool
│       │   ├── channel/         # PrivilegedChannel、ShizukuChannel、ShizukuUserService、ShizukuUiDriver
│       │   ├── safety/          # SafetyGate、DeviceResourceArbitrator、BlacklistPolicy
│       │   ├── data/            # Room Database、Entity、DAO、EncryptedKeyStore
│       │   └── ui/              # MainConsoleScreen、SessionWorkbenchDrawer、ConfigModals、MentionSlashSheet
│       ├── main/aidl/           # IPrivilegedDaemon.aidl
│       ├── main/assets/skills/  # 模块化 SKILL.md 技能规范
│       └── test/                # JVM 单元测试与 MockShizukuAgent 决策回归测试
├── docs/                        # 工程设计文档与 UML 模型
└── .github/workflows/           # CI 自动化测试与 APK 构建流水线
```

---

## 一键构建与验证（工程初始化后执行）

```bash
# 运行全部 JVM 单元测试与智能体决策验证
./gradlew testDebugUnitTest

# 构建 Debug 安装包
./gradlew assembleDebug

# 安装至已开启无线调试与 Shizuku 的测试设备
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
