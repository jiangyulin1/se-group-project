# 系统架构与 UML 建模文档

- **项目名称**：`ds-on-andr`
- **文档摘要**：本文档对应《软件工程》课程大作业第 5 章“UML 系统建模”与第 7 章“目标软件核心类及软件架构设计”核心要求，阐述基于纯面向对象思想的端侧分层架构、核心类图、多会话与父子智能体协同顺序图、状态机模型及模块代码归属。

## 修改记录

| 日期 | 版本 | 说明 | 作者 |
| --- | --- | --- | --- |
| 2026-12-18 | V1.0 | 完成面向对象分层架构、核心类图、并发协同顺序图与状态机建模 | 组长/架构师 |

---

## 1. 总体分层架构

系统采用 **Clean Architecture + 单向数据流 MVVM** 分层架构，划分为四个核心层次：

1. **表现层（UI Layer — Jetpack Compose）**
   - 负责极简主画布（`MainConsoleScreen`）、并发会话抽屉（`SessionWorkbenchDrawer`）、双配置模态窗（`ShizukuConfigModal`、`ModelSafetyConfigModal`）及 `@`/`/` 浮层交互；通过 `StateFlow` 订阅后台服务投影的不可变 UI 状态，不直接持有系统底层通道或业务事务逻辑。
2. **后台运行时与智能体层（Agent Runtime Layer — `AgentHostService`）**
   - 托管于 Android `ForegroundService`，独立于 UI 生命周期持续运行；包含多会话协调器 `AgentRuntimeCoordinator`、主控智能体 `CoordinatorAgent`、专用子智能体 `SubAgent` 族、四层上下文组装器 `ContextAssembler`、技能加载器 `SkillLoader` 及 OpenAI 流式客户端 `LlmClient`。
3. **工具与安全领域层（Tool & Safety Domain Layer）**
   - 统一抽象 `AgentTool` 接口并派生五大结构化工具族（`FileTool`、`AppPermTool`、`DebugTool`、`UiActionTool`、`PackageOpsTool`）；通过 `SafetyGate` 规则引擎执行风险分级与黑名单拦截，通过 `DeviceResourceArbitrator` 实施物理界面焦点与包级写入并发仲裁。
4. **底层通道与持久化层（Infrastructure Layer）**
   - 通过 `PrivilegedChannel` 接口隔离底层通信细节，生产环境由 `ShizukuChannel` 绑定运行在 `UID 2000`/`UID 0` 的常驻 `ShizukuUserService`（`daemon = true`），JVM 单元测试环境注入 `MockShizukuChannel`；状态、审计快照、技能库及推理缓存统一由 Room（SQLite）持久化，密钥由硬件级 Keystore 加密管理。

```mermaid
flowchart TB
    subgraph UI["表现层 (Jetpack Compose)"]
        Main["MainConsoleScreen + 折叠调度面板 + Diff/Tool 卡片"]
        Drawer["SessionWorkbenchDrawer (并发会话角标 + 工作台入口)"]
        Modals["双配置模态窗 (Shizuku 通道窗 / 模型与安全策略窗)"]
    end

    subgraph Runtime["后台运行时层 (AgentHostService - ForegroundService)"]
        Coord["AgentRuntimeCoordinator (多会话并发调度)"]
        Parent["CoordinatorAgent (任务拆解与汇总)"]
        Sub["SubAgent 池 (Storage / Perm / Debug / Ui / PackageOps)"]
        Ctx["ContextAssembler + SkillLoader + LlmClient"]
        Coord --> Parent --> Sub
        Parent --> Ctx
        Sub --> Ctx
    end

    subgraph Domain["工具与安全领域层"]
        Safety["SafetyGate (三级风险门控与快照触发)"]
        Arb["DeviceResourceArbitrator (屏幕互斥锁 + 包级读写锁)"]
        Tools["AgentTool 族 (File / AppPerm / Debug / UiAction / PackageOps)"]
        Tools --> Safety
        Tools --> Arb
    end

    subgraph Infra["基础设施与特权层"]
        Channel["PrivilegedChannel 接口 (ShizukuChannel / MockShizukuChannel)"]
        Daemon["ShizukuUserService (daemon=true, UID 2000/0)"]
        DB["Room (SQLite) + EncryptedKeyStore"]
    end

    UI <-->|StateFlow / Intent| Runtime
    Runtime --> Domain
    Domain --> Channel
    Channel <-->|Binder AIDL| Daemon
    Runtime <--> DB
    Domain <--> DB
```

---

## 2. 核心面向对象类图（UML Class Diagram）

本设计通过接口多态与策略模式解耦智能体调度、工具执行、安全门控与底层特权通信，核心类关系如下图所示：

```mermaid
classDiagram
    class AgentRuntimeCoordinator {
        -sessions: ConcurrentHashMap~String, SessionTask~
        -arbitrator: DeviceResourceArbitrator
        +submitPrompt(sessionId: String, text: String, mentions: List~MentionEntity~, slashSkill: String?)
        +resolveApproval(approvalId: String, decision: ApprovalDecision)
        +emergencyStopAllUiTasks()
        +observeSessionStates(): StateFlow~List~SessionSummary~~
    }

    class SessionTask {
        +sessionId: String
        +state: SessionState
        -scope: CoroutineScope
        -coordinatorAgent: CoordinatorAgent
        +startTurn(request: TurnRequest)
        +cancel()
    }

    class BaseAgent {
        <<abstract>>
        #llmClient: LlmClient
        #contextAssembler: ContextAssembler
        #toolExecutor: ToolExecutor
        +execute(goal: String, context: AgentContext)* AgentOutcome
    }

    class CoordinatorAgent {
        -subAgentFactory: SubAgentFactory
        +execute(goal: String, context: AgentContext) AgentOutcome
        +delegateParallel(tasks: List~SubTaskSpec~) List~SubAgentResult~
    }

    class SubAgent {
        +roleName: String
        -allowedTools: Set~String~
        -boundSkillId: String
        +execute(goal: String, context: AgentContext) AgentOutcome
    }

    class ContextAssembler {
        -skillLoader: SkillLoader
        -decisionCacheDao: ToolDecisionCacheDao
        +assemble(sessionId: String, mentions: List~MentionEntity~, activeSkillIds: List~String~) PromptPayload
        +truncateToolOutput(raw: String, maxChars: Int) String
    }

    class SafetyGate {
        -policyRepo: SafetyPolicyRepository
        -snapshotDao: AuditSnapshotDao
        +evaluate(call: ToolInvocation, context: ExecutionContext) GateDecision
        +captureSnapshot(call: ToolInvocation) AuditSnapshot?
        +rollbackSnapshot(snapshotId: String) RollbackResult
    }

    class DeviceResourceArbitrator {
        -uiScreenMutex: Mutex
        -packageLocks: ConcurrentHashMap~String, Mutex~
        +withUiLock(ownerSessionId: String, block: suspend () -> T) T
        +withPackageWriteLock(packageName: String, block: suspend () -> T) T
    }

    class AgentTool {
        <<interface>>
        +name: String
        +riskLevel: RiskLevel
        +schema: ToolSchema
        +execute(args: JsonObject, channel: PrivilegedChannel) ToolResult
    }

    class FileTool
    class AppPermTool
    class DebugTool
    class UiActionTool
    class PackageOpsTool

    class PrivilegedChannel {
        <<interface>>
        +status(): ChannelStatus
        +execShell(cmd: String, timeoutMs: Long) ShellResult
        +dumpUiTree() UiNodeTree
        +injectInput(event: UiInputEvent) Boolean
        +streamLogcat(filter: LogFilter) Flow~String~
    }

    class ShizukuChannel {
        -daemon: IPrivilegedDaemon
        +bindDaemonService()
        +bootstrapKeepAlive(packageName: String) Boolean
    }

    class MockShizukuChannel {
        -scriptedResponses: Map~String, ShellResult~
        +recordedCommands: List~String~
    }

    AgentRuntimeCoordinator "1" *-- "0..*" SessionTask
    AgentRuntimeCoordinator --> DeviceResourceArbitrator
    SessionTask --> CoordinatorAgent
    BaseAgent <|-- CoordinatorAgent
    BaseAgent <|-- SubAgent
    CoordinatorAgent ..> SubAgent : delegates
    BaseAgent --> ContextAssembler
    BaseAgent --> SafetyGate
    SafetyGate --> AgentTool
    AgentTool <|.. FileTool
    AgentTool <|.. AppPermTool
    AgentTool <|.. DebugTool
    AgentTool <|.. UiActionTool
    AgentTool <|.. PackageOpsTool
    AgentTool ..> PrivilegedChannel : invokes
    PrivilegedChannel <|.. ShizukuChannel
    PrivilegedChannel <|.. MockShizukuChannel
```

---

## 3. 核心业务顺序图（UML Sequence Diagram）

### 3.1 多会话并发下的子智能体协同、资源仲裁与非打扰审批顺序图

下图展示用户在会话 B 中发起复合调试指令（需界面跳转 + 日志抓取 + 权限修改），同时当前界面切换至会话 A 的完整运行时交互过程：

```mermaid
sequenceDiagram
    autonumber
    actor User as 用户
    participant UI as MainConsoleScreen / Drawer
    participant Coord as AgentRuntimeCoordinator
    participant Parent as CoordinatorAgent
    participant Arb as DeviceResourceArbitrator
    participant SubUI as UiAutomatorAgent
    participant SubPerm as PermissionAuditorAgent
    participant Gate as SafetyGate
    participant DB as Room (SQLite)
    participant Shizuku as ShizukuChannel / Daemon

    User->>UI: 在会话 B 发送指令并附带 "@待测App"
    UI->>Coord: submitPrompt(sessionB, mentions=[App])
    Coord->>Parent: 启动 sessionB 协程执行
    Parent->>Parent: 拆解为并行子任务 (界面复现+抓日志 / 权限审计)

    par 并发派发子智能体
        Parent->>SubUI: delegate(UiAutomatorAgent)
        SubUI->>Arb: withUiLock(sessionB)
        Arb-->>SubUI: 获取屏幕互斥锁
        SubUI->>Shizuku: ui_launch_app + ui_read_screen + ui_tap
        Shizuku-->>SubUI: 返回控件树与执行状态
        SubUI->>Shizuku: read_logcat(pkg)
        Shizuku-->>SubUI: 返回截断后的异常日志
        Arb-->>SubUI: 释放屏幕互斥锁
        SubUI-->>Parent: 返回界面复现与日志摘要
    and
        Parent->>SubPerm: delegate(PermissionAuditorAgent)
        SubPerm->>Shizuku: inspect_app_ops(pkg)
        Shizuku-->>SubPerm: 返回 READ_CLIPBOARD=allow
        SubPerm-->>Parent: 返回越权诊断结论
    end

    Parent->>Gate: 请求执行 set_app_op(pkg, READ_CLIPBOARD, ignore)
    Gate->>Shizuku: 采集前置状态 (allow)
    Gate->>DB: 写入 audit_snapshots (待确认快照)
    Gate->>Coord: 判定为中风险且会话 B 处于后台
    Coord->>UI: 更新会话 B 状态为 WAITING_APPROVAL (抽屉红点 + 系统通知)
    Note over User,UI: 不打断用户当前正在浏览的会话 A

    User->>UI: 点击通知或抽屉红点切换至会话 B 并确认
    UI->>Coord: resolveApproval(approvalId, ALLOW_ONCE)
    Coord->>Arb: withPackageWriteLock(pkg)
    Arb->>Shizuku: 执行 cmd appops set pkg READ_CLIPBOARD ignore
    Shizuku-->>Gate: 返回退出码 0
    Gate->>DB: 更新快照状态为 APPLIED
    Parent-->>UI: 汇总全流程结果并展示一键回滚按钮
```

---

## 4. 关键状态机建模（UML State Machine）

### 4.1 并行任务会话状态机（`SessionState`）

```mermaid
stateDiagram-v2
    [*] --> IDLE : 创建会话
    IDLE --> PLANNING : 接收用户输入与 @ / 上下文
    PLANNING --> RUNNING : CoordinatorAgent 派发工具或子智能体
    RUNNING --> WAITING_LOCK : 申请屏幕互斥锁或包写锁被占用
    WAITING_LOCK --> RUNNING : 获取锁资源
    RUNNING --> WAITING_APPROVAL : SafetyGate 触发人工确认
    WAITING_APPROVAL --> RUNNING : 用户允许执行
    WAITING_APPROVAL --> CANCELLED : 用户拒绝或 30s 超时
    RUNNING --> COMPLETED : 目标达成并输出最终答复
    RUNNING --> CANCELLED : 用户点击急停或取消任务
    RUNNING --> FAILED : Shizuku 断连或不可恢复 API 错误
    COMPLETED --> PLANNING : 用户继续追问
    CANCELLED --> PLANNING : 用户重新发起指令
    FAILED --> PLANNING : 修复通道或重试请求
```

### 4.2 Shizuku 守护通道状态机（`ChannelState`）

```mermaid
stateDiagram-v2
    [*] --> NOT_INSTALLED : 未检测到 Shizuku/Sui
    NOT_INSTALLED --> SERVICE_STOPPED : 检测到安装包但 Binder 未活跃
    SERVICE_STOPPED --> UNAUTHORIZED : 收到 Binder 但未授权
    UNAUTHORIZED --> BINDING_DAEMON : Shizuku 授权通过
    BINDING_DAEMON --> READY : UserService(daemon=true) 绑定且探针通过
    BINDING_DAEMON --> SERVICE_STOPPED : 绑定超时或 Binder 死亡
    READY --> SERVICE_STOPPED : BinderDied 回调触发
```

---

## 5. 工程包结构与 5 人职责边界

| 包路径 | 核心类 | 负责角色 |
| --- | --- | --- |
| `agent/` | `AgentRuntimeCoordinator`、`CoordinatorAgent`、`SubAgent`、`ContextAssembler`、`SkillLoader`、`LlmClient` | 成员 1（组长/架构师） |
| `channel/` & `aidl/` | `PrivilegedChannel`、`ShizukuChannel`、`ShizukuUserService`、`ShizukuUiDriver`、`KeepAliveBootstrap` | 成员 2（Android 系统与 Shizuku 底层） |
| `tools/` | `FileTool`、`AppPermTool`、`DebugTool`、`UiActionTool`、`PackageOpsTool`、`ToolRegistry` | 成员 2（工具实现）+ 成员 1（Schema 定义） |
| `ui/` | `MainConsoleScreen`、`SessionWorkbenchDrawer`、`ShizukuConfigModal`、`ModelSafetyConfigModal`、`MentionSlashSheet` | 成员 3（前端 UI 工程师） |
| `safety/` & `data/` | `SafetyGate`、`DeviceResourceArbitrator`、`AppDatabase`、DAO、`EncryptedKeyStore` | 成员 4（持久化、安全与 CM） |
| `test/` & `docs/` | `MockShizukuChannel`、`AgentDecisionTest`、`SafetyGateTest`、测试报告与验收文档 | 成员 5（测试经理 & 文档经理） |
