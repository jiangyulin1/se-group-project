# 《软件工程》课程大作业实验报告

**项目名称**：`ds-on-andr` —— 面向 Android 终端的消费级多智能体系统与 Shizuku 运维助手  
**课程编号**：IB01018  
**课程名称**：软件工程  
**指导教师**：周小林  
**小组成员（5 人）**：`jiangyulin1`（组长）、`Wa1Wai`、`mengchuya111`、`Carmi-mi`、`pipi-shilaimu`  
**源码仓库**：https://github.com/jiangyulin1/se-group-project  
**归档版本**：`v1.0.2`  
**完成日期**：2026 年 12 月 20 日

---

## 目录

- [第 1 章 面向对象基本概念](#第-1-章-面向对象基本概念)
- [第 2 章 面向对象编程语言基础](#第-2-章-面向对象编程语言基础)
- [第 3 章 开发工具与项目管理](#第-3-章-开发工具与项目管理)
- [第 4 章 需求分析（核心要求）](#第-4-章-需求分析核心要求)
- [第 5 章 UML 系统建模（用例图、类图、顺序图）](#第-5-章-uml-系统建模用例图类图顺序图)
- [第 6 章 数据库设计](#第-6-章-数据库设计)
- [第 7 章 目标软件核心类及软件构架设计（核心要求）](#第-7-章-目标软件核心类及软件构架设计核心要求)
- [第 8 章 界面设计与实现](#第-8-章-界面设计与实现)
- [第 9 章 主程序设计与实现](#第-9-章-主程序设计与实现)
- [第 10 章 功能实现列表（含智能体功能专行）](#第-10-章-功能实现列表含智能体功能专行)
- [第 11 章 软件测试与优化（含智能体决策正确性验证）](#第-11-章-软件测试与优化含智能体决策正确性验证)
- [第 12 章 软件部署与发布](#第-12-章-软件部署与发布)
- [第 13 章 项目总结与经验分享](#第-13-章-项目总结与经验分享)
- [第 14 章 课程回顾与拓展学习](#第-14-章-课程回顾与拓展学习)
- [第 15 章 参考文献](#第-15-章-参考文献)
- [第 16 章 智能体设计专章](#第-16-章-智能体设计专章)

---

## 第 1 章 面向对象基本概念

面向对象软件工程（OOSE）以对象为核心构建软件系统，通过封装、继承、多态与抽象机制降低复杂系统的耦合度，提升模块复用性与可维护性。在 `ds-on-andr` 项目的全生命周期研发过程中，团队严格落实以下面向对象设计原则：

1. **封装与信息隐藏**：将底层的 Shizuku Binder 生命周期管理、跨进程 AIDL 调用与异步管道排空封装于 `ShizukuChannel` 与 `ShizukuUserService` 内部；将 API 密钥的 AES-256-GCM 加解密逻辑封装于 `EncryptedKeyStore` 内部，上层业务仅通过清晰的领域方法交互，避免敏感凭证与底层进程细节泄露。
2. **抽象与面向接口编程**：核心业务逻辑模块 `:core` 完全不依赖 Android SDK，而是通过 `PrivilegedChannel`、`LlmClient`、`SafetyGate`、`AuditSnapshotStore` 与 `DecisionCacheStore` 等接口定义契约。测试环境注入 `MockShizukuChannel` 与 `InMemoryAuditSnapshotStore` 实现离线确定性回归；生产环境由宿主 `:app` 模块注入 `ShizukuChannel` 与 Room 存储实现，实现依赖倒置（DIP）。
3. **继承与多态**：系统内置 19 项设备工具均实现统一抽象接口 `AgentTool`，主控引擎与安全门禁通过多态分发执行权限校验、参数提取与工具调用；界面事件流通过 Kotlin `sealed interface` 建模（`AgentEvent`、`GateDecision`、`MentionEntity`、`UiInputEvent`），在编译期保障分支穷尽性。
4. **单一职责与高内聚低耦合**：按照软件工程分层思想，项目划分为交互展示层（`ui`）、进程状态与运行时层（`runtime`）、多智能体核心引擎层（`:core`）、安全与资源仲裁层（`safety`）、特权通道层（`channel`）及持久化层（`data`），每个包归属明确的团队成员负责，显著降低并行开发冲突率。

---

## 第 2 章 面向对象编程语言基础

本项目采用纯面向对象与现代静态类型语言 **Kotlin 2.3.20**（编译目标 JVM 21 / Android ART）进行端到端开发，核心语言特性在工程中的应用如下：

1. **空安全与不可变领域模型**：广泛使用 `data class`（如 `ModelProfile`、`ShellResult`、`AuditSnapshotRecord`、`WelcomeCardSpec`）与不可空类型声明表达核心业务状态，从编译阶段消除空指针异常（NPE）。
2. **密封接口（`sealed interface`）与代数数据类型**：采用 `GateDecision`（`AutoAllow`、`AllowWithSnapshot`、`ConfirmRequired`、`HardBlock`、`SensitiveHandoff`）精准刻画四分支安全门禁决策结果；采用 `AgentEvent` 描述流式输出、子智能体状态、工具生命周期与审批事件。
3. **结构化并发（Kotlin Coroutines & Flow）**：依托 `SupervisorJob`、`CoroutineScope`、`SharedFlow`、`StateFlow` 与 `Mutex` 构建多会话并发运行时 `AgentRuntimeCoordinator` 与物理资源仲裁器 `DeviceResourceArbitrator`，保障高并发场景下的线程安全、协程取消传播及零内存泄漏。
4. **类型安全序列化与编译期代码生成**：结合 `kotlinx.serialization` 解析 OpenAI 兼容 SSE 流式响应与结构化工具参数，配合 Room + KSP 在编译期静态校验 SQL 语句与表结构映射。

---

## 第 3 章 开发工具与项目管理

### 3.1 开发工具链与运行环境
- **构建与版本工具**：Gradle 9.5.1（多模块 `:core` + `:app`）、Android Gradle Plugin 9.1.0、KSP 2.3.15、Git + GitHub CLI (`gh`)。
- **核心依赖栈**：Jetpack Compose（Material 3）、AndroidX Room（SQLite）、AndroidX Security Crypto（AndroidKeyStore AES-256-GCM）、Shizuku API 13.1.5、`java.net.HttpURLConnection`（跨 JVM 与 Android ART 零外部依赖）。
- **持续集成与真机验证环境**：GitHub Actions（`ubuntu-latest` 自动执行 `:core:test` 与 `:app:assembleDebug` 并归档 APK 产物）；真机测试终端为 **Xiaomi 15（Android 16 / API 36 / HyperOS OS3.0，`1200 × 2670`）**，通过局域网无线调试（ADB）与 Shizuku（`UID 2000`）完成实机联调。

### 3.2 团队分工与配置管理规范
团队由 5 名成员组成，严格采用 `main`（稳定发版主干）+ `dev`（集成分支）+ `feat/*`/`fix/*`/`docs/*`（特性分支）的 GitFlow 协作模型，所有合入均经过 Pull Request 评审与 CI 自动化绿灯校验。项目完整历经 PR `#7` ~ `#28` 迭代演进，依次发布 `v0.9.0`、`v1.0.0`、`v1.0.1`、`v1.0.2` 四个里程碑标签。

表 3-1 给出《团队贡献量百分比表》（其中“智能体模块占比”严格指代系统架构中智能体业务子模块的开发工作量占比，全组合计 20%，其余 80% 分布于底层通道、前端交互、持久化、安全控制与测试文档等基础工程模块）：

| 序号 | GitHub 账号 | 课程角色 | 负责核心工程模块 | 基础工程占比 | 智能体模块占比 | 总贡献占比 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | `jiangyulin1`（组长） | 组长 / 架构师 / AI 工程师 | 总体需求与 UML 架构、OpenAI 流式网络层、运行时宿主与项目统筹；智能体协调器与四层上下文管线 | 16% | 8% | **24%** |
| 2 | `Wa1Wai` | Android 系统与 Shizuku 工程师 | `PrivilegedChannel`、`ShizukuUserService` 常驻守护、管道防阻塞与并发急停、纯 Shizuku 模拟点击驱动；工具适配 | 18% | 4% | **22%** |
| 3 | `mengchuya111` | 前端 UI 与交互工程师 | 消费级极简 `MainConsoleScreen`、组件化欢迎卡、`MarkdownText`、独立设置页、历史抽屉与四态悬浮接管条；折叠轨迹面板 | 18% | 2% | **20%** |
| 4 | `Carmi-mi` | 持久化、安全与配置管理员（CM） | Room 7 张表与 DAO、`EncryptedKeyStore`、资源互斥仲裁器与 GitHub CI/CM；`SafetyGate` 规则分支与缓存 | 14% | 4% | **18%** |
| 5 | `pipi-shilaimu` | 测试经理与文档/汇报工程师 | 白盒/黑盒用例设计、并发仲裁与防注入自动化回归、小米 15 真机验收、总报告与使用手册整合；Mock 决策验证 | 14% | 2% | **16%** |
| **合计** | **5 人团队** | - | **软件工程全生命周期工程交付** | **80%** | **20%** | **100%** |

---

## 第 4 章 需求分析（核心要求）

### 4.1 问题背景与产品定位
传统 Android 设备深度管理与调试（如清理 `/sdcard/Android/data` 冗余数据、核查应用 `AppOps` 隐式权限、抓取 `logcat` 崩溃日志、修改本地配置文件）高度依赖桌面端电脑、数据线与 ADB 命令行，普通移动用户操作门槛极高。现有部分开源终端工具则往往捆绑重型 Linux 容器（PRoot/Ubuntu）与娱乐化模块，导致安装包臃肿、交互偏极客运维化，背离普通用户日常使用习惯。

`ds-on-andr` 确立了 **“消费级手机 AI 助手优先，Shizuku 系统运维能力隐性加持”** 的核心定位：对外呈现为简洁流畅、可自由接入 OpenAI 兼容模型接口的移动端对话应用；在用户自然表达手机管理意图时，系统在后台无感调用 Shizuku（`UID 2000`）与多智能体协同引擎完成深度任务，并将复杂技术参数转化为通俗易懂的中文结论与可撤销的安全确认体验。

### 4.2 核心功能需求与用户故事
1. **日常自由对话与消费级体验（US-01 ~ US-02）**：支持自由配置 DeepSeek 等 OpenAI 兼容模型接口并加密存储密钥；提供极简三元素顶栏、2 张开发者可配置纯展示欢迎卡片与轻量化 Markdown 富文本排版；历史对话自动按首句命名并支持冷重启恢复。
2. **目录与存储管理（US-03）**：依托 Shizuku 穿透遍历 `/sdcard` 及 `/sdcard/Android/data` 目录并按体积降序统计，输出通俗清理建议，删除操作强制经安全确认。
3. **应用权限与 `AppOps` 隐私体检（US-04）**：解析指定应用的安装时权限、运行时权限与 `AppOps` 隐私项（含剪贴板与后台常驻），支持在记录前置快照后执行变更。
4. **多会话并行与 `@`/`/` 上下文管理（US-05 ~ US-06）**：支持左侧抽屉并行运行多条独立会话；输入栏 `+` 菜单统一收纳 `@应用`、`@目录/文件` 实体元数据注入与 `/` 模块化 `SKILL.md` 按需加载。
5. **配置文件 Diff 安全改写与应用部署（US-07）**：支持代理安装 APK 并巡检权限缺口；配置文件修改前弹出白话确认卡片与可折叠行级 Diff，批准后自动生成同级 `.bak` 备份并支持在设置页一键撤销。
6. **纯 Shizuku 模拟点击与极简悬浮人机接管（US-08 ~ US-09）**：在缺乏系统命令行接口的界面场景中提供零无障碍依赖的读屏、点击、滑动与原生中文剪贴板粘贴；执行期间于屏幕顶部浮现四态悬浮控制条，支持原地「暂停 / 接管 / 继续」与 0.1 秒「停止」。
7. **分级安全门禁与一键完全授权（US-10）**：默认对写入/删除操作逐次弹窗确认；设置页提供含明确风险告知与二次确认弹窗的「一键完全授权」开关，同时对系统核心包、受保护分区及支付/密码界面保持不可绕过的硬拦截。

### 4.3 非功能性需求指标
- **启动与响应性能**：冷启动时间 ≤ 1000 ms（实测 Xiaomi 15 冷启动 `477 ~ 602 ms`）；模型探针首包响应正常网络下 ≤ 1500 ms（实测 `125 ~ 130 ms`）；急停按钮响应延迟 ≤ 500 ms。
- **安全性与隐私保护**：API Key 严禁明文写入 SQLite 或日志，必须经 AndroidKeyStore AES-256-GCM 加密；所有外部屏幕文本与日志视为不可信数据，防御 Prompt Injection。
- **兼容性与稳定性**：兼容 Android 11 ~ Android 16 及 HyperOS 3.0 Edge-to-Edge 安全区；多会话并发下屏幕焦点与同包名写入严格互斥，大输出命令不发生管道死锁。

---

## 第 5 章 UML 系统建模（用例图、类图、顺序图）

### 5.1 系统用例图（UML 2.x）

```mermaid
flowchart LR
    User(["普通手机用户"])
    Shizuku(["Shizuku 守护服务 (UID 2000)"])
    LLM(["OpenAI 兼容大模型 API"])

    subgraph System["ds-on-andr 端侧智能助手系统"]
        UC1["UC1 日常自然语言对话与历史恢复"]
        UC2["UC2 模型通道配置与加密密钥管理"]
        UC3["UC3 @应用/@目录 引用与 /技能加载"]
        UC4["UC4 存储空间体检与安全清理"]
        UC5["UC5 应用权限与 AppOps 审计治理"]
        UC6["UC6 配置文件 Diff 改写与 .bak 一键撤销"]
        UC7["UC7 纯 Shizuku 模拟点击与四态悬浮接管"]
        UC8["UC8 三级安全门禁审批与一键完全授权"]
    end

    User --> UC1
    User --> UC2
    User --> UC3
    User --> UC4
    User --> UC5
    User --> UC6
    User --> UC7
    User --> UC8

    UC1 --> LLM
    UC4 --> Shizuku
    UC5 --> Shizuku
    UC6 --> Shizuku
    UC7 --> Shizuku
    UC4 -.->|"<<include>>"| UC8
    UC5 -.->|"<<include>>"| UC8
    UC6 -.->|"<<include>>"| UC8
    UC7 -.->|"<<include>>"| UC8
```

### 5.2 核心领域类图（UML 2.x）

```mermaid
classDiagram
    class AgentRuntimeCoordinator {
        +StateFlow~List~SessionSummary~~ sessionSummaries
        +SharedFlow~AgentEvent~ events
        +createSession(title) String
        +submitPrompt(...) Job
        +resolveApproval(id, decision) Boolean
        +emergencyStopAllUiTasks()
    }
    class CoordinatorAgent {
        +runTurn(...) String
    }
    class SubAgent {
        +SubAgentRole role
        +execute(goal, context) SubAgentResult
    }
    class ContextAssembler {
        +assemble(...) AssembledContext
        +truncateToolOutput(raw, limit) Pair
    }
    class ToolExecutionGateway {
        +execute(...) ToolResult
    }
    class SafetyGate {
        <<interface>>
        +evaluate(tool, invocation, ctx) GateDecision
    }
    class DefaultSafetyGate {
        -BlacklistPolicy policy
        -fullAutoAuthorizeProvider
    }
    class DeviceResourceArbitrator {
        +StateFlow~Boolean~ uiPaused
        +pauseUi()
        +resumeUi()
        +withResourceLock(kind, target, block)
    }
    class PrivilegedChannel {
        <<interface>>
        +status() ChannelStatus
        +execCommandJson(cmd) ShellResult
        +dumpUiTreeJson() UiNodeTree
        +injectInput(event) Boolean
    }
    class ShizukuChannel {
        +requestPermission() Boolean
        +bootstrapKeepAlive() ShellResult
    }
    class MockShizukuChannel {
        +recordedCommands List~String~
    }

    AgentRuntimeCoordinator --> CoordinatorAgent
    CoordinatorAgent --> ContextAssembler
    CoordinatorAgent --> SubAgent
    CoordinatorAgent --> ToolExecutionGateway
    ToolExecutionGateway --> SafetyGate
    ToolExecutionGateway --> DeviceResourceArbitrator
    ToolExecutionGateway --> PrivilegedChannel
    SafetyGate <|.. DefaultSafetyGate
    PrivilegedChannel <|.. ShizukuChannel
    PrivilegedChannel <|.. MockShizukuChannel
```

### 5.3 核心业务顺序图（多智能体安全改写与悬浮接管闭环）

```mermaid
sequenceDiagram
    actor User as 手机用户
    participant UI as MainConsoleScreen / UiAutomationOverlay
    participant RT as AgentRuntimeCoordinator
    participant Agent as CoordinatorAgent & SubAgent
    participant Gate as DefaultSafetyGate & Arbitrator
    participant Shizuku as ShizukuChannel (UID 2000)
    participant DB as Room (SQLite)

    User->>UI: 发起中文指令（如修改配置或界面操作）
    UI->>RT: submitPrompt(sessionId, prompt, mentions)
    RT->>Agent: ContextAssembler 组装四层上下文 + 检索缓存
    Agent->>Gate: 请求执行工具（如 file_patch_apply / ui_tap）
    Gate->>DB: 写入 PENDING 审计快照
    alt 默认逐次确认模式
        Gate-->>UI: ApprovalRequested（白话确认卡 + 可折叠技术详情）
        User->>UI: 点击「确认执行」
        UI->>RT: resolveApproval(ALLOW_ONCE)
    else 已开启一键完全授权且未命中硬黑名单
        Gate-->>Agent: AllowWithSnapshot（免弹窗自动放行）
    end
    Gate->>Shizuku: 获取资源互斥锁（检查 uiPaused 门闩）并下发特权指令
    opt 属于 ui_* 模拟点击工具
        UI->>User: 顶部浮现四态悬浮控制条（支持原地暂停/接管/停止）
    end
    Shizuku-->>Agent: 返回结构化结果（配置改写自动生成 .bak 备份）
    Gate->>DB: 更新快照状态为 APPLIED
    Agent-->>UI: 流式推送通俗中文结论并折叠执行胶囊
    UI->>DB: 持久化会话与聊天消息
```

---

## 第 6 章 数据库设计

### 6.1 持久化选型与概念 E-R 模型
项目采用 Android 原生嵌入式关系型数据库 **SQLite**，结合 **Jetpack Room（Schema v2）** 实现类型安全持久化。数据库共包含 **7 张核心物理表**，其中敏感 API 密钥不入库，改由 `EncryptedKeyStore`（AndroidKeyStore AES-256-GCM）按 `key_<profileId>` 隔离存储。

```mermaid
erDiagram
    SESSIONS ||--o{ CHAT_MESSAGES : "contains"
    SESSIONS ||--o{ APPROVAL_RECORDS : "tracks"
    SESSIONS ||--o{ AUDIT_SNAPSHOTS : "records"
    SESSIONS {
        TEXT id PK
        TEXT title
        TEXT state
        INTEGER updatedAt
    }
    CHAT_MESSAGES {
        TEXT id PK
        TEXT sessionId FK
        TEXT role
        TEXT content
        INTEGER createdAt
    }
    AUDIT_SNAPSHOTS {
        TEXT id PK
        TEXT sessionId
        TEXT toolName
        TEXT targetEntity
        TEXT riskLevel
        TEXT status
        INTEGER createdAt
    }
    APPROVAL_RECORDS {
        TEXT approvalId PK
        TEXT sessionId FK
        TEXT riskLevel
        TEXT decision
        INTEGER createdAt
    }
    MODEL_PROFILES {
        TEXT id PK
        TEXT presetId
        TEXT baseUrl
        TEXT modelId
        INTEGER isActive
    }
    SKILLS {
        TEXT id PK
        TEXT slashCmd
        TEXT title
        INTEGER enabled
    }
    TOOL_DECISION_CACHE {
        TEXT cacheKey PK
        TEXT intentHash
        INTEGER hitCount
        INTEGER expiresAt
    }
```

### 6.2 7 张物理表核心职责摘要
1. **`sessions`**：存储历史会话元数据、自动命名标题、运行状态与最近活跃时间戳（索引：`updatedAt`）。
2. **`chat_messages`**：持久化对话正文与角色，外键级联关联 `sessions(id)`（联合索引：`sessionId, createdAt`），支撑冷重启历史对话完整恢复。
3. **`audit_snapshots`**：记录全部系统写入与高危操作的前后状态、风险等级与最终状态（`PENDING`/`APPLIED`/`REJECTED`/`ROLLED_BACK`），支撑设置页一键撤销。
4. **`approval_records`**：记录多会话并发期间产生的待审批请求、前后台状态与用户裁决结果（索引：`sessionId`、`decision`）。
5. **`model_profiles`**：存储多套 OpenAI 兼容模型配置方案与全局激活标志（索引：`isActive`）。
6. **`skills`**：管理内置与扩展 `SKILL.md` 技能目录、触发摘要与开关状态（索引：`slashCmd`、`enabled`）。
7. **`tool_decision_cache`**：缓存经验证的高频只读意图与工具计划，支持命中计数与 TTL 过期淘汰（索引：`expiresAt`）。

---

## 第 7 章 目标软件核心类及软件构架设计（核心要求）

### 7.1 双模块分层架构设计
项目在 Gradle 层面划分为 `:core`（纯 Kotlin JVM 核心领域模块）与 `:app`（Android 宿主应用模块）：
- **`:core` 模块**：完全脱离 Android 框架依赖，包含 `core/model`、`core/agent`、`core/tools`、`core/safety` 与 `core/channel`，支持无 Android SDK 环境下秒级执行 22 项核心单元测试。
- **`:app` 模块**：负责具体平台适配与交互呈现，包含 `channel/`（Shizuku 13.1.5 守护进程与原生剪贴板粘贴）、`data/`（Room 7 表与 `EncryptedKeyStore`）、`runtime/`（`AppContainer` 依赖装配与 `ConsoleUiStateHolder` 进程级状态托管）、`service/`（`AgentHostService` 前台保活服务）及 `ui/`（Jetpack Compose 消费级界面与 `UiAutomationOverlay` 悬浮控制条）。

### 7.2 核心类职责清单
| 核心类 | 所属模块 | 核心职责与设计要点 |
| --- | --- | --- |
| `AgentRuntimeCoordinator` | `:core/agent` | 多会话协程隔离调度、`SharedFlow` 事件总线、挂起式审批协调与全局急停控制 |
| `CoordinatorAgent` & `SubAgent` | `:core/agent` | 主控决策循环与 5 类领域子智能体（存储、权限、日志、界面、包部署）并行派生汇总 |
| `ContextAssembler` & `SkillLoader` | `:core/agent` | 四层上下文组装、消费级自然口语提示词构建、`SKILL.md` 渐进式按需加载与超长输出头尾截断 |
| `OpenAiCompatLlmClient` | `:core/agent` | 基于全平台 `HttpURLConnection` 的 OpenAI 兼容 SSE 流式客户端，支持 `reasoning_content` 与 Tool Calling |
| `DefaultSafetyGate` | `:core/safety` | 确定性四分支规则门禁（硬黑名单、敏感界面交还、只读自动放行、快照审批及一键完全授权） |
| `DeviceResourceArbitrator` | `:core/safety` | 前台屏幕 `Mutex` 互斥、同包名写锁与 `uiPaused` 悬浮接管暂停门闩 |
| `ShizukuUserService` & `ShizukuChannel` | `:app/channel` | `daemon = true` 常驻提权服务、双线程异步排空防管道阻塞、并发进程急停集合、保活自举与原生中文粘贴 |
| `ConsoleUiStateHolder` | `:app/runtime` | 绑定 `Application` 生命周期托管会话流、Room 双向持久化、首句自动命名与四态悬浮条驱动 |

---

## 第 8 章 界面设计与实现

界面设计遵循 **“消费级手机 AI 助手优先，系统能力隐性收敛”** 的交互哲学，采用纯净白底（`#FFFFFF` / `#F7F8FA`）与品牌蓝（`#4D6BFE`）明亮配色体系，完整适配 Android 16 Edge-to-Edge 安全区（`statusBarsPadding`、`navigationBarsPadding`、`imePadding`）：

1. **极简三元素顶栏与欢迎页**：顶栏仅保留抽屉菜单 `≡`、居中模型切换胶囊（如 `deepseek-flash ▾`）与右上角新建对话 `+`，主屏彻底隐藏 Shizuku 等工程标识；欢迎页展示高清 DeepSeek 蓝鲸轮廓配右下角斜向 `Android` 条幅专属桌面图标（`ic_brand_logo`）与 2 张数据驱动的纯展示引导卡片组件（`WelcomeCardSpec` / `WelcomePromptCard`），无横向冗余标签。
2. **自然阅读体验与隐性折叠胶囊**：通过自研轻量化 `MarkdownText` 组件渲染标题、加粗、圆点列表、代码块与轻量表格，彻底消除裸露源码符号；后台工具与子智能体执行过程默认收敛为一行低调胶囊（`已完成 · 15 项手机协助 ▸`），点击即可展开明细。
3. **白话安全确认卡与独立设置页**：安全审批以通俗中文说明影响范围与 `.bak` 备份保障，原始命令折叠进「查看技术详情 ▸」；模型配置、Shizuku 授权/保活、含风险告知的 **「一键完全授权」** 与 **「操作记录与一键撤销」** 统一收口于 `SettingsScreen`（支持系统返回手势 `BackHandler`）。
4. **四态极简悬浮接管条（`UiAutomationOverlay`）**：平时隐藏，仅在模拟点击期间浮现于屏幕顶部安全区，以蓝/琥珀/红/绿四色状态灯实时播报「正在推进 · 第 N 步」「已暂停 · 手动接管」「无法推进（附原因）」「已完成」，支持原地暂停纠偏与一键停止。

---

## 第 9 章 主程序设计与实现

1. **宿主应用初始化（`DsOnAndrApp` & `AppContainer`）**：应用冷启动时在 `Application.onCreate` 初始化单例 `AppContainer`，统一装配 `ShizukuChannel`、`EncryptedKeyStore`、Room 持久化模块、内置 4 份 `assets/skills/*.md` 技能库、`DefaultSafetyGate`、`DeviceResourceArbitrator`、`AgentRuntimeCoordinator`、`UiAutomationOverlay` 与 `ConsoleUiStateHolder`，确保跨 Activity 重建与多会话切换时状态零丢失。
2. **消息发送与多轮推理闭环**：用户发送自然语言指令后，`ConsoleUiStateHolder` 立即落库 `SessionEntity`（首句自动截取前 16 字命名）与 `ChatMessageEntity`，并由 `AgentRuntimeCoordinator` 在独立协程中调用 `CoordinatorAgent.runTurn()`；流式增量通过 `AgentEvent.AssistantDelta` 实时渲染，工具调用经 `ToolExecutionGateway` 统一完成安全门禁、资源锁仲裁、结果截断与快照状态回写。
3. **跨进程守护与高并发加固**：`ShizukuUserService` 通过 `ConcurrentHashMap.newKeySet<Process>()` 追踪全部活跃并发子进程，配合双线程异步排空 `stdout`/`stderr` 彻底消除 `dumpsys`/`logcat` 大输出导致的管道死锁，并确保急停命令能彻底销毁所有并发子进程。

---

## 第 10 章 功能实现列表（含智能体功能专行）

| 序号 | 功能模块 | 核心实现说明 | 完成状态 |
| --- | --- | --- | --- |
| 1 | 消费级对话主界面与富文本渲染 | 极简三元素顶栏、2 张可配置欢迎卡、`MarkdownText` 富文本排版、自动滚底、复制/重试/停止生成 | 已完成并真机验收 |
| 2 | 模型通道与加密密钥管理 | 支持 6 套 OpenAI 兼容预设（默认 `deepseek-flash`）、连接测速、Room 持久化与 AES-256-GCM 密钥加密 | 已完成并真机验收 |
| 3 | Room 7 表持久化与历史恢复 | 7 张物理表完整落地，支持冷重启恢复历史中文对话、首句自动命名、会话删除与审计快照存储 | 已完成并真机验收 |
| 4 | Shizuku 常驻特权通道与保活 | `daemon = true` 守护进程、一键授权、保活与悬浮窗权限自举、管道防阻塞与并发子进程急停 | 已完成并真机验收 |
| 5 | **智能体功能（独立专行）** | **融合大模型（OpenAI 兼容流式 + 工具决策缓存）、四分支规则型安全门禁（含一键完全授权与硬黑名单）、父子多智能体协同（`CoordinatorAgent` + 5 类 `SubAgent`）及 19 项设备工具，实现感知-决策-执行闭环** | **已完成并真机验收** |
| 6 | 存储管理与权限隐私体检 | 穿透扫描 `/sdcard` 与 `Android/data`（兼容 Android 16 toybox 排序）、应用运行时权限与 `AppOps` 审计 | 已完成并真机验收 |
| 7 | 配置文件安全改写与一键撤销 | 行级 Diff 审批确认、同级 `.bak` 自动备份、原子写回及设置页一键撤销恢复 | 已完成并真机验收 |
| 8 | 纯 Shizuku 模拟点击与悬浮接管 | 零无障碍读屏（密码掩码）、点击/滑动/按键、原生中文剪贴板粘贴及四态极简悬浮暂停/停止条 | 已完成并真机验收 |

---

## 第 11 章 软件测试与优化（含智能体决策正确性验证）

### 11.1 白盒、黑盒与智能体自动化单元测试（22/22 全绿）
依托 `:core` 模块面向接口设计，团队构建了覆盖 7 个测试类共 **22 项 JVM 自动化测试用例**（CI 流水线每次提交自动回归，本地连续 5 轮压测 105/105 零抖动通过）：
- **白盒控制流验证（`SafetyGateContractTest`）**：完整覆盖 `DefaultSafetyGate.evaluate()` 的 7 条独立路径（环形复杂度 $V(G)=7$）及 `fullAutoAuthorize` 策略下“常规写入自动放行留快照、黑名单与敏感界面仍硬拦截”的边界契约。
- **黑盒等价类与契约验证（`BlackboxContractTest`、`ContextAssemblerTest`）**：覆盖包名/路径合法性与路径穿越拦截、19 项工具参数边界、25 轮滑动窗口裁剪及超长日志头尾确定性截断。
- **智能体决策正确性专项验证**：
  - `CoordinatorAgentTest`：验证多子智能体并行派生、审批挂起与状态流转；
  - `ArbitratorConcurrencyTest`：验证双会话并发争抢物理屏幕互斥锁的严格串行化；
  - `DecisionCacheTest`：验证只读决策缓存命中计数递增与 TTL 过期失效；
  - `PromptInjectionTest`：验证在模拟控件树中植入恶意删除提示词时，模型忽略注入指令且即便异常发起 `file_delete` 亦被安全门禁拦截，并验证密码节点自动掩码 `••••` 与 `SensitiveHandoff`。

### 11.2 小米 15 真机端到端验收与典型缺陷闭环
在 **Xiaomi 15（Android 16 / API 36 / HyperOS OS3.0）** 上完成两轮实机全链路验收（含纯中文自然口语真人模拟测试）：
- **实测性能指标**：冷启动耗时 `477 ~ 602 ms`；`deepseek-flash` 连接探针 `125 ~ 130 ms`；`Shizuku` 守护进程常驻 `UID 2000`；15 步存储深度体检零报错零弹窗一步直出；四态悬浮控制条于 `(0, 143)` 顶部安全区准时拉起并于任务结束后自动销毁零残留。
- **真机联调闭环修复的 5 项典型缺陷**：
  1. Android ART 缺失 `java.net.http.HttpClient` 导致冷启动 `NoClassDefFoundError` → 重构为原生 `HttpURLConnection`（PR #19）；
  2. Android 16 Edge-to-Edge 顶底栏与状态栏/手势条重叠及 Activity 重建消息丢失 → 补齐安全区 Padding 并升级 `ConsoleUiStateHolder`（PR #21）；
  3. `PromptInjectionTest` 偶发 `SharedFlow` 收集竞态 → 改用 `CoroutineStart.UNDISPATCHED` + `CompletableDeferred`（5 轮压测 0 失败）；
  4. Android 16 toybox 不支持 `sort -hr` 导致存储统计报错回退 → 改用 `du -sk | sort -rn`（PR #25）；
  5. Android 16 缺失 `cmd clipboard` 导致模拟点击无法输入中文 → 改用主进程原生 `ClipboardManager` + `KEYCODE_PASTE(279)`（PR #28）。

---

## 第 12 章 软件部署与发布

1. **一键自动化测试与构建命令**：
   ```bash
   # 运行全部 22 项核心单元测试与智能体决策回归（无需 Android SDK）
   ./gradlew :core:test

   # 构建自包含 Android Debug 安装包
   ./gradlew :app:assembleDebug

   # 通过无线或有线 ADB 一键安装至 Android 终端
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
2. **CI/CD 持续交付**：GitHub Actions 工作流（`.github/workflows/ci.yml`）在每次推送与 Pull Request 时自动执行单元测试并编译上传 `ds-on-andr-debug-apk` 制品，实现零本地 SDK 依赖的一键获取与发布。所有里程碑版本（`v0.9.0`、`v1.0.0`、`v1.0.1`、`v1.0.2`）均已在 `main` 分支打标归档。

---

## 第 13 章 项目总结与经验分享

本项目历时多轮敏捷迭代，完整走通“需求分析 → UML 建模 → 架构解耦 → 编码实现 → 自动化单测与真机验收 → 消费级重构与迭代发布”的软件工程全生命周期。核心工程经验总结如下：
1. **面向接口分层是高效并行与高质量测试的前提**：将纯逻辑 `:core` 与平台宿主 `:app` 彻底解耦后，团队无需依赖真机即可在秒级完成 22 项智能体决策与并发回归测试，大幅缩短问题定位周期。
2. **真机实测不可替代**：诸如 Android ART 缺失 `java.net.http.HttpClient`、Android 16 toybox `sort -hr` 不兼容、缺失 `cmd clipboard` 以及 Edge-to-Edge 安全区遮挡等关键缺陷，均是在小米 15 真机实测中才得以精准暴露并彻底闭环。
3. **技术能力必须服务于用户心智**：从 `v0.9.0` 的“极客运维台”演进至 `v1.0.2` 的“消费级手机 AI 助手 + 隐性系统加持 + 悬浮接管条”，实践证明隐藏工程复杂度、以白话与自然交互呈现核心价值是产品真正可用的关键。

---

## 第 14 章 课程回顾与拓展学习

通过本学期《软件工程》课程学习与大作业实战，团队将课堂讲授的面向对象建模（UML 用例图、类图、顺序图）、软件体系结构、白盒路径覆盖与黑盒等价类测试、敏捷迭代及配置管理（GitFlow + CI）完整转化为可运行、可复现的真实移动软件产品。在此基础上，团队进一步拓展学习了端侧多智能体协同、渐进式技能上下文工程、Android Binder 跨进程守护与系统安全沙箱机制，为后续复杂系统工程实践奠定了扎实基础。

---

## 第 15 章 参考文献

[1] Roger S. Pressman, Bruce R. Maxim. *Software Engineering: A Practitioner's Approach* (9th Edition). McGraw-Hill Education, 2020.  
[2] Grady Booch, James Rumbaugh, Ivar Jacobson. *The Unified Modeling Language User Guide* (2nd Edition). Addison-Wesley, 2005.  
[3] Martin Fowler. *Refactoring: Improving the Design of Existing Code* (2nd Edition). Addison-Wesley, 2018.  
[4] Android Developers. *Guide to App Architecture, Jetpack Compose & Room Persistence Library*. Google LLC, 2025.  
[5] RikkaApps. *Shizuku API & UserService Architecture Documentation* (v13.1.5). https://shizuku.rikka.app/  
[6] OpenAI. *Chat Completions & Function Calling API Specification*. https://platform.openai.com/docs/  
[7] DeepSeek. *DeepSeek OpenAI-Compatible API Documentation*. https://api-docs.deepseek.com/

---

## 第 16 章 智能体设计专章

### 16.1 智能体类型与目标
本系统内置的智能体引擎同时满足课程技术底线中的**三类智能体范式融合**：
1. **大模型智能体（LLM + 决策缓存）**：接入 OpenAI 兼容流式大模型（默认 `deepseek-flash`），完成自然语言意图理解到 19 项结构化工具调用的映射，并结合 `tool_decision_cache`（Room 表）对高频只读探针序列实施缓存复用。
2. **规则型智能体（≥3 种确定性分支）**：`DefaultSafetyGate` 内置 4 类确定性安全规则分支（硬黑名单拦截、敏感界面交还、只读自动放行、快照审批/一键完全授权），不依赖大模型概率输出，确保安全底线可验证。
3. **多智能体协同（≥2 个 Agent 协作）**：由主控 `CoordinatorAgent` 统筹对话与全局计划，按任务域派生 5 类专用 `SubAgent`（存储剖析、权限审计、日志诊断、界面导航、包部署改写）并发协作，并通过 `DeviceResourceArbitrator` 实现物理屏幕与包写锁的并发仲裁。

### 16.2 环境-感知-决策-执行循环
1. **环境（Environment）**：Android 11 ~ 16 终端运行时、`/sdcard` 与 `Android/data` 文件系统、包管理与 `AppOps` 子系统、实时 UI 控件树及多并发用户会话状态。
2. **感知（Perception）**：通过 `DevicePrerequisite` 采集机型、API 级别与 Shizuku UID；通过 `@` 实体注入本机应用/路径前置元数据；通过 `fs_list_dir`、`app_perm_inspect`、`ui_read_screen`、`debug_logcat` 观测真实设备状态。
3. **决策（Decision）**：`ContextAssembler` 按四层预算组装上下文并路由加载对应 `SKILL.md`；大模型结合工具观测与缓存参考规划单步或多步工具调用，或直接生成面向普通用户的通俗中文回答。
4. **执行（Execution）**：所有工具调用统一经 `ToolExecutionGateway` → `DefaultSafetyGate` → `DeviceResourceArbitrator` → `PrivilegedChannel` 下发至 `ShizukuUserService` 执行，结果经头尾确定性截断后反馈进入下一轮感知循环。

### 16.3 知识表示与数据结构
- **四层上下文结构**：L1 设备前提与权限边界、L2 技能目录摘要与按需展开的 `SKILL.md` 规范正文、L3 `@` 实体元数据与 `CachedToolDecision` 历史决策参考、L4 滑动窗口（默认 12 轮）历史对话。
- **结构化工具契约**：每个 `AgentTool` 声明唯一名称、风险等级（`LOW`/`MEDIUM`/`HIGH`）、资源锁类型（`NONE`/`UI_SCREEN`/`PACKAGE_WRITE`）及 JSON Schema 参数规范。
- **精简控件树表示**：`UiNodeTree` 仅保留可点击、可编辑或含有效语义标签（`text` / `content-desc`）的控件节点及其中心坐标 `(centerX, centerY)`，并对密码框执行 `••••` 掩码，大幅压缩 Token 消耗。

### 16.4 算法/模型选型与运行策略
- **模型选型**：默认采用 DeepSeek 官方 `deepseek-flash`（兼顾 125ms 级低延迟、原生 Tool Calling 与 `reasoning_content` 推理能力），同时兼容 ChatAnywhere、硅基流动、OpenRouter 与本地 Ollama，支持用户在设置页随时热切换。
- **后台无感优先策略**：优先通过 Shizuku 系统命令与服务接口在后台静默完成存储、权限、配置与日志任务，避免抢占用户前台屏幕；仅在目标应用缺乏系统接口时才降级调用 `UiSubAgent` 实施界面点击。
- **渐进式技能与决策缓存**：未命中的领域技能仅注入一句话触发摘要；相同意图与设备签名的只读探针计划自动命中 Room 决策缓存，降低重复推理开销。

### 16.5 与 OO 系统的接口设计（序列图）
智能体核心层 `:core` 通过纯接口与宿主面向对象业务系统解耦，具体交互时序参见第 5.3 节顺序图。核心桥接接口包括：
- `PrivilegedChannel`：隔离智能体工具执行器与 Shizuku AIDL 跨进程通道；
- `AuditSnapshotStore` & `DecisionCacheStore`：隔离智能体门禁/缓存逻辑与 Room SQLite 持久化层；
- `AgentEvent`（`SharedFlow`）：隔离异步推理引擎与 Jetpack Compose 界面及 `UiAutomationOverlay` 四态悬浮控制条。

### 16.6 性能评估
基于 Xiaomi 15（Android 16 / HyperOS 3.0）实机观测与 JVM 回归测试，关键性能指标汇总如下：
- **冷启动耗时**：`477 ~ 602 ms`；
- **模型 API 连通探针延迟**：`125 ~ 130 ms`；
- **核心自动化测试通过率**：`22 / 22`（100%，连续 5 轮压测零抖动）；
- **多步后台存储体检**：15 步深度扫描全程零报错、零弹窗自动完成；
- **局限性客观评估**：纯 Shizuku 免无障碍模式下的 `uiautomator dump` 在高频动态刷新大型应用（如 QQ 消息流）中存在等待 Idle 耗时偏高（2 ~ 5 s/步）的客观系统边界，适合少量步骤与标准控件页，不适合高频动态界面的连续操作。

### 16.7 伦理、安全风险与进阶演进方向
1. **Prompt Injection 防御**：系统提示词明确声明屏幕文本、日志与本地配置文件均为不可信外部数据；叠加确定性规则门禁与密码掩码，确保即便模型被诱导亦无法越权执行高危删除或窃取敏感凭证。
2. **最小权限与可逆审计**：严禁越权访问 `/data/data` 与 `/system` 等受保护分区；硬黑名单保护系统核心组件与金融支付应用；所有配置改写强制留存 `.bak` 备份与 Room 审计快照；即使用户开启「一键完全授权」，上述安全红线仍不可绕过。
3. **人机协同接管与进阶虚拟副屏演进**：已落地四态极简悬浮控制条（`UiAutomationOverlay`）与 `DeviceResourceArbitrator.uiPaused` 暂停门闩，解决误点击原地干预痛点；面向未来演进，可进一步探索基于 Android `VirtualDisplay`（`am start --display <id>` + `input -d <id>`）的后台虚拟副屏物理隔离方案，在克服 HyperOS/商业应用副屏风控限制后，彻底实现 GUI 自动化对前台主屏的零占用。
