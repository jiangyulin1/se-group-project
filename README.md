# ds-on-andr

《软件工程》课程期末大作业项目：**运行于 Android 终端本地的 Shizuku 系统运维与多智能体调试平台**。

`ds-on-andr` 将传统桌面端基于数据线与 ADB 命令行的设备调试能力迁移至移动端本地，依托 **Shizuku（UID 2000 / Sui UID 0）常驻守护进程**、**多会话并发运行时**与**父子智能体协同调度引擎**，实现目录存储管理（含 `/sdcard/Android/data`）、应用权限与 `AppOps` 审计回滚、`logcat` 崩溃诊断、纯 Shizuku 界面模拟点击自动化，以及应用包部署安装与配置文件差异化改写。

---

## 系统核心架构特性

1. **端侧纯原生面向对象架构**：基于 Kotlin、Jetpack Compose、Room（SQLite）与 Shizuku SDK 构建，脱离重型 Linux/Node 容器，单 APK 体积轻量且冷启动迅速。
2. **多会话并发与父子智能体协作**：支持多条独立运维会话在后台并发推进；主控协调智能体（`CoordinatorAgent`）按任务域派生专用子智能体（存储剖析、权限审计、日志诊断、界面导航、包部署改写），并通过设备资源仲裁器保证物理屏幕焦点与同包名写操作的互斥安全。
3. **Shizuku 常驻守护与系统策略豁免**：通过 `daemon = true` 模式的 Shizuku `UserService` 独立进程配合 `AgentHostService` 前台服务及系统后台运行白名单授权，保障长耗时任务在 HyperOS 等强管控系统下的持续稳定运行。
4. **`@` 设备实体引用与 `/` 技能按需加载**：输入区通过 `@` 挂载本机应用与目录前置上下文，通过 `/` 或意图路由动态加载模块化 `SKILL.md` 规范，结合上下文窗口裁剪与工具决策缓存提升推理精度。
5. **三级安全门控与快照回滚**：只读探针自动放行，可逆变更记录变更前快照至 Room 数据库以支持一键回滚，默认对删除、安装及配置写回展示真实预览并确认；完全授权可放行常规写入，原始命令与危险/未知点击仍逐次确认，恢复须核对当前状态与备份。

---

## 开发文档索引

| 文档 | 内容范围 |
| --- | --- |
| [01-需求分析与用户故事](docs/01-需求分析与用户故事.md) | 研究背景、UML 用例图、11 项结构化用户故事及非功能性指标 |
| [02-产品功能与界面设计](docs/02-产品功能与界面设计.md) | DeepSeek 极简设计语言规范、抽屉与双配置窗、`@`/`/` 交互、后台审批与子智能体面板 |
| [03-系统架构与UML建模](docs/03-系统架构与UML建模.md) | 分层面向对象架构、核心类图、多会话与子智能体协同顺序图、包归属划分 |
| [04-数据库设计](docs/04-数据库设计.md) | Room (SQLite) 概念模型 E-R、逻辑模型、8 张物理表结构（含审批、模型方案与应用设置表）与索引约束 |
| [05-接口与工具协议设计](docs/05-接口与工具协议设计.md) | OpenAI 兼容流式 API 规范、Shizuku UserService AIDL 协议与结构化工具契约 |
| [06-智能体设计专章](docs/06-智能体设计专章.md) | 第 16 章专章：感知-决策-执行闭环、4 层上下文与 Skill 路由、资源仲裁、缓存与伦理风险 |
| [07-测试计划与白盒黑盒用例](docs/07-测试计划与白盒黑盒用例.md) | 白盒流图与环形复杂度、黑盒等价类用例、MockShizukuAgent 决策正确性验证 |
| [08-敏捷开发记录与团队分工](docs/08-敏捷开发记录与团队分工.md) | 5 人团队分工及贡献比表（单列智能体模块）、三轮 Sprint 开发记录与里程碑计划 |
| [09-软件使用手册](docs/09-软件使用手册.md) | 安装配置、日常对话、手机系统协助、一键完全授权与悬浮接管条操作说明 |
| [最终课程交付物汇总](deliverables/README-交付清单核对.md) | 16 章课程实验报告、12 页课堂分享 PPT 与 5 人发言稿、团队贡献 Excel 及 3 分钟演示脚本 |
| [构建和发行配置](docs/CM-release.md) | CI 结构/包体验证、正式证书注入与签名校验、待团队完成的发行步骤 |
| [需求遗漏修复跟踪](docs/devlog/requirements-remediation.md) | Room、SafetyGate 与 CI 的逐项修复及验证边界 |
| [CONTRIBUTING](docs/CONTRIBUTING.md) | GitHub 分支模型、Commit 规范、Pull Request 评审清单与版本标签约定 |

---

## 工程目录结构

```text
ds-on-andr/
├── core/                        # 纯 Kotlin JVM 核心领域与多智能体引擎模块（支持无 SDK 本地单测）
│   └── src/main/kotlin/io/github/jiangyulin1/dsonandr/core/
│       ├── agent/               # AgentRuntimeCoordinator、CoordinatorAgent、SubAgent、ContextAssembler、SkillLoader、LlmClient
│       ├── channel/             # PrivilegedChannel 接口与 MockShizukuChannel 回归桩
│       ├── model/               # 领域模型、工具调用与事件协议
│       ├── safety/              # DefaultSafetyGate、DeviceResourceArbitrator、BlacklistPolicy
│       └── tools/               # BuiltinToolCatalog（19 项结构化工具契约与执行器）
├── app/                         # Android 宿主应用模块（Jetpack Compose + Room + Shizuku 13.1.5）
│   └── src/main/
│       ├── aidl/                # IPrivilegedDaemon.aidl（Shizuku UserService 跨进程契约）
│       ├── assets/skills/       # 4 份内置 SKILL.md 领域操作规范
│       └── kotlin/io/github/jiangyulin1/dsonandr/
│           ├── channel/         # ShizukuChannel、ShizukuUserService（daemon=true 常驻守护）
│           ├── data/            # AppDatabase（8 张 Room 表）、DAO、RoomStores、EncryptedKeyStore
│           ├── runtime/         # AppContainer、ConsoleUiStateHolder、AgentHostService、ModelPresetCatalog
│           └── ui/              # MainActivity、MainConsoleScreen、ConfigModals、MentionSlashSheet
├── docs/                        # 9 份全生命周期软件工程文档、UML 建模与开发归档日志
└── .github/workflows/ci.yml     # CI 自动化测试（:core:test）与 Android Debug APK 构建流水线
```

---

## 一键构建与验证

```bash
# 1. 运行纯 Kotlin 核心模块单元测试与智能体决策验证（无需 Android SDK）
./gradlew :core:test

# 2. 构建 Android Debug 安装包（需配置 ANDROID_HOME 或通过 GitHub Actions CI 自动构建）
./gradlew :app:assembleDebug

# 3. 安装到已连接并授权的测试设备
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.jiangyulin1.dsonandr/.ui.MainActivity
```

---

## 验证范围与课堂材料

- **版本**　终版归档标签为 `v1.1.2`（提交 `45fb86c`），源码 `main`/`dev` 已包含该版本及演示视频归档。说明：随 Release 提供的 Debug APK 由 CI `assembleDebug` 直接构建，内部 `versionName` 默认为 `1.0.3-dev`（`versionCode` 10300），发布批次与源码标签以 `v1.1.2` 为准；正式 Release 工作流通过 `-PreleaseVersionName` 传入标签版本。
- **自动化回归**　[CI 51341542272](https://github.com/jiangyulin1/se-group-project/actions/runs/51341542272) 的 20 份 JUnit XML 包含核心 53 项和宿主 26 项，共 **79 项全部通过**（失败/错误/跳过均为 0）。[按测试类查看](deliverables/自动化回归核对表.md)。该次构建还校验了 Room v3 八表结构、未签名 Release 和临时证书签名流程。
- **实机记录**　Xiaomi 15（Android 16 / HyperOS 3.0）已在终版安装包上完成配置与 Shizuku UID 2000 基座检查、7 步存储体检、配置 Diff 改写与一键撤销、跨应用计算器悬浮接管四段验收，1080p 实录约 1 分 48 秒。真实模型推理需连接兼容模型服务，系统级操作需启动并授权 Shizuku。
- **课程材料**　[38 页实验报告 PDF](deliverables/ds-on-andr-课程大作业实验报告.pdf)（16 章含目录，按敏捷模板细化五条生命周期主线）、[12 页课堂汇报 PPT](deliverables/ds-on-andr-课堂汇报-讲解版.pptx)、[五人发言稿](deliverables/课堂分享PPT-12页与5人发言稿.md)、[使用手册](docs/09-软件使用手册.md)、[课堂汇报与交付清单](deliverables/README-交付清单核对.md)。
