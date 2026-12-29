# ds-on-andr 课程大作业实验报告

软件工程 IB01018，指导教师周小林。项目组成员：江育林（202401104031，组长）、许修华（202400202125，`Wa1Wai`）、周景焕（202400202126）、杨智华（202400202127）、蔡维康（202400802119）。

归档基线：Release `v1.1.2`（提交 `45fb86c`）；终版 CI：`51341542272`（79 项 JUnit 全部通过）。

# 第 1 章 面向对象基本概念

本章说明项目如何用封装、抽象、继承、多态与组合划分职责，并解释为什么“模型建议”“用户批准”和“设备真实执行”必须分开建模。

## 1.1 从运维问题识别对象与职责

用户在聊天框中提出“检查下载目录并把某个配置参数从 3 改为 5”时，系统涉及四类职责：理解意图的对话职责、维护会话与任务的生命周期职责、判断操作能否执行的安全职责、与 Android 系统交互的设备职责。项目没有把这些问题塞进一个 Activity 或一段提示词，而是分别交给有明确边界的对象。

| 面向对象概念 | 项目中的类或接口 | 具体职责与封装边界 |
| --- | --- | --- |
| 封装 | `AgentRuntimeCoordinator` | 内部管理会话表、运行任务、协程作用域与审批事件，对外只暴露提交提示词、取消会话、裁决审批等方法 |
| 抽象 | `PrivilegedChannel` | 以 `ToolResult` 统一表达列目录、读文件、查权限、读控件树、模拟点击等能力，屏蔽 Shizuku、AIDL 与 Shell 细节 |
| 多态 | `ShizukuChannel` / `MockShizukuChannel` | 同一 `ToolExecutionGateway` 在真机走 Binder 与 Shizuku 命令，在 JVM 测试记录方法名、参数与写入次数 |
| 继承 | `ShizukuUserService : IPrivilegedDaemon.Stub()` | 继承 AIDL 生成的 Binder 存根并实现 14 个跨进程接口方法 |
| 组合 | `CoordinatorAgent` | 组合 `LlmClient`、`ContextAssembler`、`ToolRegistry` 与 `ToolExecutionGateway`，按需创建角色子智能体 |
| 值对象/密封类 | `ToolInvocation`、`GateDecision`、`MentionEntity` | 用不可变数据类和密封类型表达调用上下文与裁决分支，避免字符串判断状态 |

## 1.2 为什么把审批对象与执行对象分开

以配置文件修改为例，模型给出的只是修改建议。系统先通过 `MutationAudit.prepare` 读取真实文件并生成差异预览和版本标识，再由 `DefaultSafetyGate` 返回 `ConfirmRequired`。用户在卡片上点击的是一次具体审批请求（`approvalId`），并不直接调用文件写入函数。真正写回前，网关还要检查当前文件版本是否与预览时一致。

审批记录保存在 `approval_records` 表，回答“谁在什么时间对哪次请求作了什么决定”；审计快照保存在 `audit_snapshots` 表，回答“执行前状态是什么、执行后实际核实到什么状态”。即使审批为同意，快照状态仍可能是 `APPLIED`、`REJECTED` 或 `UNKNOWN`。这一设计在第 7、9、11 章分别对应接口、代码和测试证据。

# 第 2 章 面向对象编程语言基础

项目使用 Kotlin 与协程实现纯面向对象模型，利用类型系统、密封层级与结构化并发降低并发运维中的状态错误。

## 2.1 Kotlin 类型系统在项目中的用法

| Kotlin 机制 | 项目类型示例 | 解决的工程问题 |
| --- | --- | --- |
| `data class` | `ModelProfile`、`ToolInvocation` | 自动生成 `copy` 与相等性比较，便于不可变更新与差异比较 |
| `sealed interface` / `sealed class` | `GateDecision`、`MentionEntity` | `when` 穷举硬拦截、敏感交还、自动放行、带快照放行、请求确认五个分支 |
| 可空类型与默认值 | `pendingApprovalId: String?`、`snapshotId: String?` | 显式区分“尚无审批/快照”与空字符串，避免 NPE 被静默吞掉 |
| 枚举 | `SessionState`、`ChannelState`、`RiskLevel`、`AuditStatus` | 把会话八态、通道五态和审计结论限制在合法集合内 |
| 接口 + SAM/对象表达式 | `LlmClient`、`SafetyGate`、`AuditSnapshotStore` | 测试可注入脚本模型、内存仓储或固定时钟，不依赖网络和真实时钟 |
| 扩展函数与序列化 | `JsonObject.str/int`、kotlinx.serialization | 统一解析模型参数与 JSON 列，减少重复样板代码 |

## 2.2 协程、互斥与共享状态

跨领域任务由 `coroutineScope` 与 `async` 并行派发，使用 `awaitAll` 收集结果。协程并发解决的是“等待模型或设备响应时不空等”，但手机只有一块物理屏幕，因此不能把并行直接等同于同时点击。`DeviceResourceArbitrator.withResourceLock` 按 `ResourceLockKind`（如 `UI_SCREEN`、`PACKAGE_WRITE`）对冲突目标串行化，锁覆盖状态采集、审批、执行和结果记录全过程。

界面状态通过 `StateFlow` 暴露最新快照，增量文本通过事件流发送。`RoomApprovalRecordStore` 的 DAO 条件更新返回受影响行数，`resolve` 断言更新行数必须为 1，从数据库层面阻止两个线程或旧通知对同一 `approvalId` 重复裁决。

## 2.3 空安全、资源释放与异常边界

代码对 `path`、`package_name` 等必填参数采用显式非空检查并返回 `ERR_INVALID_ARGS`，不把 Kotlin 空指针异常抛给协程外层。设备命令执行在 `finally` 中把进程从 `activeProcesses` 移除；读取标准输出与错误流使用守护线程，避免主线程永久阻塞。捕获 `CancellationException` 时不将其当作普通失败吞掉，而是在 `NonCancellable` 上下文中更新审计状态后重新抛出，符合协程取消语义。

# 第 3 章 开发工具与项目管理

本章说明开发环境、分支与版本模型、团队协作闭环，以及基础工程和智能体模块贡献占比的统计口径。

## 3.1 工具链与构建环境

| 类别 | 选型与版本 | 用途 |
| --- | --- | --- |
| 开发语言与 JDK | Kotlin（JVM target 21），CI 使用 JDK 21 | `:core` 纯 JVM 领域逻辑与 `:app` Android 宿主编译 |
| Android 构建 | Gradle 9.5.1 Wrapper，AGP + Kotlin Compose 插件，KSP | 编译 Compose UI、Room 注解与数据库 Schema 导出 |
| Android SDK | `compileSdk=35`、`targetSdk=35`、`minSdk=29`（Android 10） | 课堂真机为 Android 16（API 36），向下兼容至 API 29 |
| 持久化与网络 | Room v3（SQLite）、OkHttp/`HttpURLConnection` 兼容层 | 本地事务持久化与 OpenAI 兼容流式接口 |
| 特权通道 | Shizuku SDK 13.1.5、AIDL `UserService`（`daemon=true`） | 以 shell UID 2000 执行本地特权操作 |
| 建模与文档 | StarUML（`.mdj` 源工程）、Markdown、Python 校验脚本 | UML 2.x 模型、文档生成与 Schema/APK 校验 |

## 3.2 敏捷迭代、分支策略与 PR 闭环

项目按三轮 Sprint 推进，采用“任务分支 → 提交信息（Conventional Commits）→ Pull Request 到 `dev` → 组员 Review/Approve → CI 通过后合入 → 里程碑合入 `main` 并打标签”的协作流程。核心接口或工具字段变更要求附带自测和回归说明，不能仅凭口头确认合并。

| 阶段 | 代表性 PR / 标签 | 形成的工程产物 |
| --- | --- | --- |
| 选题与需求建模 | Issue #3、PR #7、#11、#34 | 11 项用户故事、UML 模型、Shizuku 工具契约初稿 |
| 核心编码与联调 | PR #8、#12、#14、#19、#25 | 多智能体核心、Room、Shizuku 守护、Compose 界面、ART 网络兼容修复 |
| 安全与持久化加固 | PR #20、#29～#32 | 管道防阻塞与急停、Room v1→v3 无损迁移、审批持久化、快照回滚验证 |
| 封版与终期归档 | `v1.1.1`、`v1.1.2`（提交 `45fb86c`）、CI `51341542272` | 修复空白草稿会话重复与删除增生缺陷，79 项测试全绿并归档 APK 与真机视频 |

## 3.3 团队分工与贡献统计口径

下表与提交的 `团队贡献量百分比表.xlsx` 一致。基础工程占比与智能体模块占比都以整个项目工作量为分母，五人基础工程合计 80%、智能体模块合计 20%、总贡献 100%；课程评分权重中“智能体功能与性能”占 30%，与人力投入占比不是同一概念。

**表 3-1 团队贡献比例（与 Excel 占比公式一致）**
| 成员（GitHub） | 姓名与学号 | 主要职责 | 基础工程 | 智能体 | 合计 |
| --- | --- | --- | --- | --- | --- |
| jiangyulin1 | 江育林（202401104031） | 组长、总体架构、模型层与智能体协调器 | 16% | 8% | 24% |
| Wa1Wai | 许修华（202400202125） | Shizuku 常驻守护、系统通道、工具适配与并发急停 | 18% | 4% | 22% |
| mengchuya111 | 周景焕（202400202126） | Compose 界面、确认卡、设置页与悬浮接管交互 | 18% | 2% | 20% |
| Carmi-mi | 杨智华（202400202127） | Room v3 迁移、审批持久化、安全策略与 CM/CI | 14% | 4% | 18% |
| pipi-shilaimu | 蔡维康（202400802119） | 测试管理、自动化验证、StarUML 与交付文档 | 14% | 2% | 16% |
| 合计 | 5 人团队 | 基础工程 80% + 智能体模块 20% | 80% | 20% | 100% |

本组协作记录可通过公开仓库的 PR、Review、提交与 Actions 页面交叉核验。许修华（`Wa1Wai`）的独立可追溯贡献包括：PR #10 校正 19 项工具契约与 AIDL 边界；在审查 PR #14 时发现大输出管道互等和单 `activeProcess` 并发急停遗漏问题并提交 PR #20 修复（获 `pipi-shilaimu`、`jiangyulin1` 两人 Approve 后合入）；PR #35 补充 `SYSTEM_ALERT_WINDOW` 悬浮窗豁免说明与协作索引。

# 第 4 章 需求分析

需求分析对应课程“需求分析（核心要求）”。本章按敏捷模板的“基本信息表 + 详细信息（作为/我希望/以便）+ 编号验收条件”展开，并给出非功能约束和全生命周期追踪矩阵。

## 4.1 目的、范围与参与者

本部分规约 `ds-on-andr`（Android 本地 Shizuku 系统运维与多智能体调试平台）的功能与非功能需求，作为第 5～12 章设计、编码、测试和部署验收的依据。系统边界是“装在用户手机上的 Android 应用 + 独立 Shizuku 守护进程”，不包含大模型权重训练和 Shizuku 框架本身。

| 参与者/外部系统 | 类型 | 与系统的关系与约束 |
| --- | --- | --- |
| 手机用户 / 开发者 | 主参与者 | 通过自然语言、`@` 实体、`/` 技能提出任务；对高风险写入作出确认、拒绝或接管决定 |
| OpenAI 兼容模型服务 | 外部支撑系统 | 接收上下文和工具 JSON Schema，返回文本或 `tool_calls`；返回内容不直接构成执行授权 |
| Shizuku / Sui 服务 | 外部特权服务 | 提供 `UID 2000`（或 Sui `UID 0`）运行环境；未安装、未启动、未授权是三种不同前置状态 |
| Android 系统（PackageManager/AppOps/ActivityManager/窗口与剪贴板） | 受管资源 | 决定权限、应用状态、前台页面和输入注入的真实结果，结果以系统回读为准 |
| Room / SQLite | 内部持久化资源 | 保存会话、消息、审批、审计快照、技能、缓存、模型配置和应用设置 |

## 4.2 用户故事基本信息总表

项目共整理 11 项用户故事（US-001～US-011）。下表补全模板要求的基本信息字段；处理人已由早期的“成员 N”占位统一替换为实名成员，计划时间以课程第 14～18 周与三轮 Sprint 表示（不编造不存在的精确日历日期）。

**表 4-1 11 项用户故事基本信息汇总**
| 编号与名称 | 优先级 | 迭代 | 状态 | 处理人 | 需求分类 |
| --- | --- | --- | --- | --- | --- |
| **US-001** Shizuku 常驻通道配置与系统保活自举 | High | 迭代一 | 已交付/需求冻结 | 许修华（Shizuku 底层）；周景焕（配置窗 UI） | 特权通道与常驻保活 |
| **US-002** 大模型 API 通道配置与连通性测试 | High | 迭代一 | 已交付/需求冻结 | 江育林（架构师）；周景焕（前端 UI） | 模型接口配置 |
| **US-003** 多会话并发执行与父子智能体协同调度 | High | 迭代一 | 已交付/需求冻结 | 江育林（AgentRuntimeCoordinator）；杨智华（资源仲裁） | 多智能体运行时 |
| **US-004** `@` 设备实体引用与 `/` 技能调用 | High | 迭代二 | 已交付/需求冻结 | 周景焕（交互选择器）；江育林（ContextAssembler） | 上下文注入与技能路由 |
| **US-005** 文件与 `Android/data` 存储空间分析及安全清理 | High | 迭代二 | 已交付/需求冻结 | 许修华（FileTool）；杨智华（SafetyGate） | 文件与存储管理 |
| **US-006** 应用权限与 `AppOps` 隐私审计及一键回滚 | High | 迭代二 | 已交付/需求冻结 | 许修华（AppPermTool）；杨智华（Room 快照） | 权限治理与快照恢复 |
| **US-007** `logcat` 日志抓取与组件状态诊断 | Medium | 迭代二 | 已交付/需求冻结 | 许修华（DebugTool）；江育林（LogDiagnoserAgent） | 开发者调试 |
| **US-008** 纯 Shizuku 界面模拟点击与联合调试 | High | 迭代二 | 已交付/需求冻结 | 许修华（ShizukuUiDriver）；杨智华（SafetyGate） | 纯 Shizuku UI 自动化 |
| **US-009** 应用包代理下载安装、权限自检与配置文件 Diff 改写 | High | 迭代三 | 已交付/需求冻结 | 许修华（PackageOpsTool & FileTool）；杨智华（SafetyGate & 备份） | 包部署与配置运维 |
| **US-010** 后台并发任务审批提醒与全局安全拦截 | High | 迭代二 | 已交付/需求冻结 | 杨智华（SafetyGate）；周景焕（UI 通知与抽屉） | 安全门控与非打扰审批 |
| **US-011** Skill 知识包管理与上下文窗口裁剪 | Medium | 迭代三 | 已交付/需求冻结 | 江育林（SkillLoader & ContextAssembler）；杨智华（Room 缓存） | 上下文工程 |

## 4.3 核心用户故事的详细信息与验收条件

为控制报告篇幅并完整展示模板深度，以下选取 6 项直接支撑核心打分链路的用户故事给出完整卡片（基本信息、三段式故事描述、编号验收条件）。其余 5 项故事（US-002、US-004、US-007、US-008、US-011）的完整验收条件已收录在随包提交的敏捷过程文档 `01-用户故事与需求说明.docx` 中。

### 【US-001】Shizuku 常驻通道配置与系统保活自举

| 项目 | 内容 | 项目 | 内容 |
| --- | --- | --- | --- |
| 优先级 / 迭代 | High / 迭代一（Sprint 1）（第14～18周） | 状态 | 已交付（需求冻结） |
| 处理人 | 许修华（Shizuku 底层）；周景焕（配置窗 UI） | 需求分类 | 特权通道与常驻保活 |

**详细信息**

- **作为**：运行 HyperOS 等高管控 ROM 的设备用户
- **我希望**：在配置窗口中完成 Shizuku 授权与通道探针检测，并一键应用系统后台保活白名单策略
- **以便**：使后台守护进程（`daemon = true`）与多会话任务服务稳定持续运行，避免锁屏或切换界面后被系统冻结

**验收条件**

1. 配置窗口精确呈现四种运行态：`未安装 Shizuku`、`服务未运行`、`已运行待授权`、`已就绪（显示 UID 2000 或 UID 0）`。
2. 点击“请求授权”拉起官方 Shizuku 授权弹窗，授权结果回调后界面状态在 300ms 内完成同步。
3. 点击“执行通道自检”通过 `IPrivilegedDaemon` 实际测试 `id`、`/sdcard/Android/data` 可读性及输入注入能力（提示检查 HyperOS“USB 调试（安全设置）”）。
4. 提供“系统保活自举”开关，经用户确认后执行电池优化白名单与 `RUN_ANY_IN_BACKGROUND` 授权，并开启前台常驻通知服务。

### 【US-003】多会话并发执行与父子智能体协同调度

| 项目 | 内容 | 项目 | 内容 |
| --- | --- | --- | --- |
| 优先级 / 迭代 | High / 迭代一（Sprint 1）（第14～18周） | 状态 | 已交付（需求冻结） |
| 处理人 | 江育林（AgentRuntimeCoordinator）；杨智华（资源仲裁） | 需求分类 | 多智能体运行时 |

**详细信息**

- **作为**：需要同时处理多项手机调试与巡检任务的开发者
- **我希望**：系统支持多条运维会话在后台并行执行，主控智能体能够将复杂指令拆解并委派给专用子智能体协同完成
- **以便**：在进行长耗时文件扫描或持续日志监控的同时，继续开展其他会话任务并保持上下文互不干扰

**验收条件**

1. 多个会话在独立协程作用域与状态机中并发运行，互不阻塞，会话抽屉实时呈现各会话运行状态。
2. 针对跨领域复合请求，`CoordinatorAgent` 自动派生对应领域的 `SubAgent`（如存储分析、权限审计、日志排错、界面操作、包部署改写），各子智能体在独立隔离上下文中运行。
3. 对话主界面以可折叠的“思考与子任务调度”面板展示各子智能体的实时进度、状态与耗时。
4. `DeviceResourceArbitrator` 对物理屏幕焦点（UI 点击）与同包名写操作实施互斥排队调度，确保并发安全。

### 【US-005】文件与 `Android/data` 存储空间分析及安全清理

| 项目 | 内容 | 项目 | 内容 |
| --- | --- | --- | --- |
| 优先级 / 迭代 | High / 迭代二（Sprint 2）（第14～18周） | 状态 | 已交付（需求冻结） |
| 处理人 | 许修华（FileTool）；杨智华（SafetyGate） | 需求分类 | 文件与存储管理 |

**详细信息**

- **作为**：清理手机大体积缓存与残留文件的用户
- **我希望**：指示智能体扫描 `/sdcard` 及 `/sdcard/Android/data` 下指定目录的占用分布，并在审阅待删清单后安全清理
- **以便**：高效释放存储空间，同时防止误删个人数据与系统关键文件

**验收条件**

1. `FileTool` 支持列目录、容量排序统计（`stat_storage`）、关键词检索、文件读取与移动重命名。
2. 只读扫描与统计指令由 `SafetyGate` 自动放行并输出结构化目录占用摘要。
3. `delete_file` 删除请求触发高风险拦截，确认卡完整列出待删路径清单与总字节数，用户明确授权后执行。
4. 系统核心分区及受保护路径在黑名单策略中禁止修改或删除。

### 【US-006】应用权限与 `AppOps` 隐私审计及一键回滚

| 项目 | 内容 | 项目 | 内容 |
| --- | --- | --- | --- |
| 优先级 / 迭代 | High / 迭代二（Sprint 2）（第14～18周） | 状态 | 已交付（需求冻结） |
| 处理人 | 许修华（AppPermTool）；杨智华（Room 快照） | 需求分类 | 权限治理与快照恢复 |

**详细信息**

- **作为**：关注隐私安全与后台功耗的用户
- **我希望**：检索指定应用的运行时危险权限与 `AppOps` 隐蔽权限状态，对越权项目执行收紧或应用停用，并在出现兼容异常时一键恢复原状
- **以便**：实现细粒度的应用行为管控且具备完整的可逆保障

**验收条件**

1. 结构化解析并展示目标应用的运行时权限及核心 `AppOps` 状态（如 `READ_CLIPBOARD`、`RUN_IN_BACKGROUND`、`FINE_LOCATION`）。
2. 支持授予/撤销运行时权限、切换 `AppOps` 模式（`allow`/`ignore`/`deny`）以及冻结/解冻非系统核心应用。
3. 任意权限或启用状态写入执行前，系统自动采集原始值作为前置快照持久化至 Room 数据库 `audit_snapshots` 表。
4. 用户可在工具结果卡片或审计时间线中点击“回滚”，恢复变更前的权限配置并记录回滚日志。

### 【US-009】应用包代理下载安装、权限自检与配置文件 Diff 改写

| 项目 | 内容 | 项目 | 内容 |
| --- | --- | --- | --- |
| 优先级 / 迭代 | High / 迭代三（Sprint 3）（第14～18周） | 状态 | 已交付（需求冻结） |
| 处理人 | 许修华（PackageOpsTool & FileTool）；杨智华（SafetyGate & 备份） | 需求分类 | 包部署与配置运维 |

**详细信息**

- **作为**：在设备上部署开源工具服务或调试配置参数的用户
- **我希望**：由智能体协助下载指定来源的 APK 安装包并经 Shizuku 完成安装，随后自动检查运行所需权限，并在我确认 Diff 对比后直接修改本地配置文件
- **以便**：形成“部署安装 → 权限自检补齐 → 配置生效”的完整端侧运维流

**验收条件**

1. 支持由用户提供或确认下载地址，完成下载后校验文件大小与包签名/包名元信息，经 `SafetyGate` 确认后调用 Shizuku `pm install` 完成安装。
2. 安装完成后自动巡检目标包缺失的运行时权限或 `AppOps` 限制（如存储、通知、后台运行），并生成建议修补列表供用户确认。
3. 修改配置文件前，先读取原文并生成逐行 Diff 差异预览卡，确认写入前自动在同目录或系统缓存区生成 `.bak` 备份文件，支持一键还原。

### 【US-010】后台并发任务审批提醒与全局安全拦截

| 项目 | 内容 | 项目 | 内容 |
| --- | --- | --- | --- |
| 优先级 / 迭代 | High / 迭代二（Sprint 2）（第14～18周） | 状态 | 已交付（需求冻结） |
| 处理人 | 杨智华（SafetyGate）；周景焕（UI 通知与抽屉） | 需求分类 | 安全门控与非打扰审批 |

**详细信息**

- **作为**：同时开启多个后台并发会话的用户
- **我希望**：当前正在交互的会话不被后台任务弹窗强行打断，同时能通过侧栏角标与系统通知及时感知后台会话的待审批请求
- **以便**：在保持流畅操作体验的前提下严格把控高风险系统操作

**验收条件**

1. 当前前台活跃会话触发待审批事件时，在当前界面底部平滑拉起确认卡片。
2. 非当前前台的后台会话触发待审批事件时，会话状态切换为 `WAITING_APPROVAL`，左侧会话抽屉对应条目亮起红点角标，并向系统通知栏发送带直达跳转能力的待审批通知，不强行覆盖当前屏幕。
3. 确认卡包含风险级别、目标实体、完整执行参数与倒计时自动拒绝保护。

## 4.4 非功能需求与设计约束

| 非功能维度 | 可检查的约束指标 | 验证方式与当前证据 |
| --- | --- | --- |
| 安全性 | `/data/data`、`/data/user`、`/system`、`/vendor` 与 `..` 穿越路径拒绝；受保护包和敏感输入页阻断 | `SafetyGate.evaluate` 白盒分支与 `ToolBoundaryTest`、`SafetyIntegrationTest` |
| 一致性 | 审批后目标 revision 或页面指纹变化时拒绝执行；恢复时不得用旧快照覆盖新修改 | `changedPreviewVersionPreventsTheWrite` 等 5 项文件恢复测试 |
| 可用性与保活 | Shizuku 五态明确区分；未就绪可引导授权/保活自举；断连后下次状态查询可重绑 | 真机视频第 1 段显示通道就绪与身份探针；历史 `daemon=true` 记录 |
| 实时与超时 | 审批默认 30 秒超时自动拒绝；守护命令超时可配置并钳制在 100～60000 ms | `approvalTimeoutIsRecordedAndDoesNotExecuteTheChange` 与 `execCommandJson` 参数钳制 |
| 可测试性 | 核心决策不依赖 Android SDK、真实模型密钥或物理手机 | 核心 53 项 JVM 测试在 GitHub Actions 无设备环境通过 |
| 隐私与密钥隔离 | API Key 不进 Room `model_profiles` 表，由 `EncryptedKeyStore` 加密保存；模型重定向不携带密钥 | `CredentialAndProfileTest`（6 项）与 `ModelEndpointTest`（3 项） |

## 4.5 需求到设计、编码、测试与部署的追踪矩阵

| 需求域（用户故事） | 建模位置 | 编码落点 | 验证证据 | 部署/操作落点 |
| --- | --- | --- | --- | --- |
| 通道与模型配置（US-001/002） | 图 5-5 Shizuku 状态机；第 8.3 节双配置窗 | `ShizukuChannel`、`ConfigModals`、`EncryptedKeyStore` | 真机视频配置段；凭据单测 | 第 12.5 节初始配置步骤 |
| 多会话与父子协同（US-003/011） | 图 5-3 顺序图；图 5-4 会话状态机 | `AgentRuntimeCoordinator`、`AgentCore` | `CoordinatorAgentTest`（4 项）、`ArbitratorConcurrencyTest`（3 项） | 左侧会话抽屉与子任务折叠面板 |
| 实体引用与存储清理（US-004/005） | 图 5-1 用例图；文件工具契约 | `ContextAssembler`、`file_list`、`file_delete` | 真机视频 7 步存储体检；删除确认测试 | 输入栏 `+` 引用与 `/存储清理` |
| 权限审计与回滚（US-006） | 类图 `SafetyGate`/`AuditSnapshotStore` | `app_perm_inspect`、`app_op_set`、`MutationAudit` | `appOpChangeStoresOriginalStateApprovalAndVerifiedRollback` | 设置页审计记录与撤销入口 |
| 配置 Diff 改写（US-009） | 图 5-3 顺序图、表 7-2/7-3 接口契约 | `file_patch_apply`、`writeFileWithBackupCheckedJson` | `FilePreviewAndRecoveryTest`（5 项）；视频改写与撤销段 | 第 12.5 节配置改写与撤销步骤 |
| 审批提醒与敏感交还（US-010） | 状态机 `WAITING_APPROVAL`；确认卡 UI | `PendingApprovalQueue`、`UiSafetyGuard`、悬浮条 | `SafetyIntegrationTest`（11 项）、`ToolBoundaryTest`（6 项） | 底部确认卡、通知角标、四态悬浮条 |

# 第 5 章 UML 系统建模

本章依据课程底线给出 UML 2.x 用例图、类图、顺序图三类必备模型，并补充状态机与包图。所有图均来自团队 StarUML 工程 `ds-on-andr.mdj` 或按实际代码整理，文字说明用于把图中省略的实现细节讲清楚。

## 5.1 系统用例模型

![图 5-1 系统用例图](uml/01_系统用例图.png)

图 5-1 用例模型：参与者、系统边界与用例关系（来源：团队 StarUML 工程）

| 建模要素 | 图中内容 | 语义说明 |
| --- | --- | --- |
| 参与者（Actor） | 手机用户/开发者、Shizuku/Sui 守护服务、OpenAI 兼容模型服务 | 用户是交互发起者；后两者是系统边界外的支撑参与者 |
| 用例（Use Case） | 通道保活、模型与安全策略配置、多会话调度、@ 引用、/ 技能、存储巡检、权限审计、日志诊断、界面自动化、包部署与配置改写、风险确认审批 | 覆盖 11 项用户故事，不只列“增删改查” |
| 关系 | 参与者关联（实线箭头）；`include`（调度包含实体解析、技能加载与授权判断）；`extend`（具体运维任务在调度流程上扩展） | `include` 是执行主流程不可省略的子步骤；`extend` 是按条件触发的扩展 |
| 边界约束 | 查看目录的授权不包含删除目录；开启完全授权也不豁免敏感密码页交还 | 防止把“调用过用例”误解为“获得任意系统权限” |

## 5.2 核心领域类模型

![图 5-2 核心领域类图](uml/02_核心领域类图.png)

图 5-2 核心类图：协调器、网关、安全策略与设备通道的职责关系（来源：团队 StarUML 工程）

| 类/接口 | 关键属性或依赖 | 关键方法 | 主要关系（多重性/方向） |
| --- | --- | --- | --- |
| `CoordinatorAgent` | `llmClient`、`contextAssembler`、`gateway`、`registry` | `run` / 工具循环处理 | 1 个主控可调用多个 `ToolExecutionGateway` 接口；按需组合子智能体 |
| `AgentRuntimeCoordinator` | 会话映射、运行 Job、审批队列 | `submitPrompt`、`cancel`、`resolveApproval` | 1 对多管理会话运行时状态，向主控传递 `AgentRunEnv` |
| `ToolExecutionGateway` | `toolRegistry`、`channel`、`safetyGate`、`arbitrator`、`approvalStore` | `runToolCall` | 依赖 `PrivilegedChannel`、`SafetyGate`、`DeviceResourceArbitrator` |
| `SafetyGate` / `DefaultSafetyGate` | `snapshotStore`、`configurationProvider` | `evaluate`、`markSnapshotOutcome` | 组合/使用 `AuditSnapshotStore`（接口，内存与 Room 两种实现） |
| `PrivilegedChannel` | 无状态接口抽象 | 目录/路径、Shell、控件树、点击输入、文件写回、APK 安装、急停 | 两个实现：`ShizukuChannel`（真机）与 `MockShizukuChannel`（测试） |
| `AgentTool` 实现类 | `name`、`riskLevel`、`lockKind`、`schema` | `extractTargetEntity`、`execute` | `ToolRegistry` 注册 19 个具体工具对象 |

类图保留主干类与接口关系以突出可读性，具体字段与方法签名以源码和第 7 章接口表为准；UML 模型文件 `.mdj` 已随提交材料一并提供，便于老师在 StarUML 中打开核对类名与关系端点。

## 5.3 系统操作顺序模型

![图 5-3 多智能体安全执行顺序图](uml/03_多智能体安全执行顺序图.png)

图 5-3 顺序图：从用户请求到安全执行与反馈的消息序列（来源：团队 StarUML 工程）

| 消息顺序段 | 发起者 → 接收者 | 消息与分支条件 | 代码对应 |
| --- | --- | --- | --- |
| 1 提交 | UI → `AgentRuntimeCoordinator` | 提交会话编号、文本、`@` 引用和 `/` 技能 | `submitPrompt` |
| 2 组装与决策 | 协调器 → 主控 → `LlmClient` | 组装四层上下文与可用工具 Schema，流式返回文本或工具调用 | `ContextAssembler`、`AgentCore` |
| 3 委派（可选） | 主控 → 子智能体（并发） | 命中 `delegate_subagents` 时按角色创建隔离上下文并 `async` 执行 | `handleDelegateSubAgents` |
| 4 工具校验 | 子/主智能体 → 网关 → `SafetyGate` | 参数解析、路径规范化、资源锁、快照准备、风险裁决 | `ToolExecutionGateway.runCheckedCall` |
| 5 人工审批（条件分支） | 网关 → 审批队列/用户 → 网关 | `ConfirmRequired` 时挂起并设超时；拒绝/超时直接返回 | `approvalPrompter.requestApproval` |
| 6 执行与核验 | 网关 → `PrivilegedChannel` → Shizuku/系统 | 再次核对屏幕指纹与目标版本，执行后回读结果并更新快照 | `tool.execute`、`MutationAudit` |
| 7 汇总反馈 | 工具结果 → 主控 → UI | 工具消息回填对话，必要时进入下一轮推理，最终持久化并刷新 StateFlow | `conversation.add(role="tool")` |

图中主干强调正常协作路径；实际代码比简图多出三类保护：审批后版本复核（`ERR_TARGET_CHANGED`）、输入前控件树指纹复核（`ERR_UI_CHANGED`）、命令返回但状态未核实（`ERR_OUTCOME_UNKNOWN`）。第 11 章分别用测试用例验证这三条保护路径。

## 5.4 状态机模型：会话状态与 Shizuku 通道状态

![图 5-4 并行会话状态机](uml/04_并行会话状态机图.png)

图 5-4 会话状态机（`SessionState`）：区分等待资源与等待审批（来源：StarUML 工程）

会话状态包括空闲/初始、规划中（`PLANNING`）、运行中（`RUNNING`）、等待资源、等待审批（`WAITING_APPROVAL`）、已完成（`COMPLETED`）、已失败（`FAILED`）与已取消（`CANCELLED`）。需要注意建模边界：课程交付图把完成/失败/取消画向结束节点表达“单轮任务闭环”；实际 `submitPrompt` 允许用户在同一历史 `sessionId` 上继续追问，再次触发进入 `PLANNING`。仓库已建立 Issue #38 跟踪在 `.mdj` 中补画“新指令回到规划中”迁移，本报告以代码行为作补充说明，不把图误读成“会话只能聊一轮”。

![图 5-5 Shizuku 通道状态机](uml/05_Shizuku通道状态机图.png)

图 5-5 Shizuku 通道状态机（`ChannelState`）：五种状态与重连迁移（来源：StarUML 工程）

| Shizuku 状态 | 进入条件 | 允许的迁移与恢复动作 |
| --- | --- | --- |
| `NOT_INSTALLED` | 系统未安装 Shizuku 客户端且非 Sui 环境 | 引导安装 Shizuku 后重新探测，不在此态调用守护命令 |
| `SERVICE_STOPPED` | 已安装但 Binder 不存在或服务未启动 | 引导无线调试/ADB 启动 Shizuku，或重试探测 |
| `UNAUTHORIZED` | 服务在线但本应用未获授权 | 发起官方授权请求，授权回调后进入绑定 |
| `BINDING_DAEMON` | 已授权，正在通过 `UserService` 参数绑定 `daemon=true` 守护 | 绑定成功并探针确认后转 `READY`；异常或断开回退 |
| `READY` | Binder 存活且身份探针返回有效 UID | 执行 AIDL 调用；Binder 死亡或权限撤销后断连，下次查询触发重绑 |

## 5.5 需求与建模的对应关系小结

用例图回答“谁为了什么目标使用系统”（对应第 4 章用户故事）；类图回答“静态职责放在哪个对象上、通过哪个接口协作”；顺序图回答“一次配置改写中对象间按什么先后顺序传递消息、人工审批在哪里打断流程”；状态机回答“长时间运行的会话和设备连接在异常、超时、断连下如何转移”。四类模型共同约束第 9 章代码，而不是独立于代码的装饰插图。

# 第 6 章 数据库设计

本章按敏捷数据库模板的“简介 → 概念模型 / 逻辑模型 / 物理模型 / 数据库类型 → 每张表的表说明 / 表结构 / 表约束”展开。字段信息直接取自 Room 导出的 `3.json` 与 `PersistenceEntities.kt`。

## 6.1 简介：目的与范围

**目的**：规范端侧多会话运维数据的持久化结构，保证对话历史、审批决定、设备变更审计与配置状态在进程重启后可恢复，并为权限/配置回滚提供变更前依据。**范围**：覆盖 Room `AppDatabase` 第 3 版全部 8 张 SQLite 表（58 个字段）及其外键、索引和事务边界；模型 API Key 的密文存储由 `EncryptedKeyStore` 单独负责，不属于明文数据库字段范围。

## 6.2 概念模型、逻辑模型、物理模型与数据库类型

| 设计层次 | 内容 |
| --- | --- |
| 概念模型（E-R） | 核心实体为会话、消息、审批、审计快照、技能、工具缓存、模型方案和应用设置。一个会话拥有多条消息和多条审批记录；审计快照按会话编号关联但独立留存；其余实体按各自业务主键独立管理 |
| 逻辑模型（关系模式） | 关系主键均非自增：`sessions(id)`、`chat_messages(id)`、`approval_records(approvalId)`、`audit_snapshots(id)`、`skills(id)`、`tool_decision_cache(cacheKey)`、`model_profiles(id)`、`app_settings(key)` |
| 物理模型 | SQLite 列亲和类型为 `TEXT` 与 `INTEGER`（Boolean 以 0/1 存为 INTEGER）。建立 `sessionId + createdAt` 复合索引及状态、更新时间、过期时间等单列索引；两张子表通过外键实现级联删除 |
| 数据库类型 | 嵌入式 SQLite，通过 Android Room（`AppDatabase`，version = 3，`exportSchema = true`）访问，导出 Schema 文件 `3.json` 纳入仓库并由 CI 与 KSP 输出核对 |

![图 6-1 Room v3 八表 E-R 结构](figures/er.png)

图 6-1 Room v3 实体关系图：实线为外键级联，虚线为逻辑关联

## 6.3 八张物理表的表说明、表结构与表约束

下表中“非空”严格按 SQLite `NOT NULL` 判断；`def` 为 Kotlin 构造参数默认值，未标注 `@ColumnInfo(defaultValue=...)` 的字段在 SQLite 层没有 DEFAULT 约束，插入时由仓储代码显式传值。

**6.3.1 sessions（主键 `id`）**

**表说明**：会话表：保存每条并行运维会话的标题、状态机状态、活动子任务数与当前待审批编号。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `id` | String | TEXT | 是 | 是 | 无 |
| `title` | String | TEXT | 是 | — | 无 |
| `state` | String | TEXT | 是 | — | 无 |
| `activeSubAgentCount` | Int | INTEGER | 是 | — | `0` |
| `pendingApprovalId` | String? | TEXT | 否 | — | `null` |
| `updatedAt` | Long | INTEGER | 是 | — | 无 |

**表约束**：主键 `PRIMARY KEY(id)`；非空列受 `NOT NULL` 约束；索引：updatedAt 索引；外键：无数据库外键（按 sessionId 逻辑关联，不随会话级联删除）。

**6.3.2 chat_messages（主键 `id`）**

**表说明**：消息表：保存用户/助手消息正文、@ 实体引用、已加载 Skill 与子智能体轨迹；删除会话时级联删除。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `id` | String | TEXT | 是 | 是 | 无 |
| `sessionId` | String | TEXT | 是 | — | 无 |
| `role` | String | TEXT | 是 | — | 无 |
| `content` | String | TEXT | 是 | — | 无 |
| `mentionsJson` | String | TEXT | 是 | — | `"[]"` |
| `loadedSkillsJson` | String | TEXT | 是 | — | `"[]"` |
| `subAgentTracesJson` | String | TEXT | 是 | — | `"[]"` |
| `createdAt` | Long | INTEGER | 是 | — | 无 |

**表约束**：主键 `PRIMARY KEY(id)`；非空列受 `NOT NULL` 约束；索引：sessionId + createdAt 索引；外键：sessionId → sessions(id)，ON DELETE CASCADE。

**6.3.3 audit_snapshots（主键 `id`）**

**表说明**：审计快照表：保存变更前状态、执行后状态、回滚动作与核验结论；不设置级联外键，会话删除后仍可追溯。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `id` | String | TEXT | 是 | 是 | 无 |
| `sessionId` | String | TEXT | 是 | — | 无 |
| `toolName` | String | TEXT | 是 | — | 无 |
| `targetEntity` | String | TEXT | 是 | — | 无 |
| `riskLevel` | String | TEXT | 是 | — | 无 |
| `beforeStateJson` | String | TEXT | 是 | — | 无 |
| `afterStateJson` | String? | TEXT | 否 | — | `null` |
| `rollbackActionJson` | String? | TEXT | 否 | — | `null` |
| `status` | String | TEXT | 是 | — | `"PENDING"` |
| `createdAt` | Long | INTEGER | 是 | — | 无 |

**表约束**：主键 `PRIMARY KEY(id)`；非空列受 `NOT NULL` 约束；索引：sessionId 索引、status 索引、createdAt 索引；外键：无数据库外键（按 sessionId 逻辑关联，不随会话级联删除）。

**6.3.4 skills（主键 `id`）**

**表说明**：技能表：保存 / 快捷技能命令、标题、触发摘要、SKILL.md 正文、允许工具集合及启用状态。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `id` | String | TEXT | 是 | 是 | 无 |
| `slashCmd` | String | TEXT | 是 | — | 无 |
| `title` | String | TEXT | 是 | — | 无 |
| `triggerSummary` | String | TEXT | 是 | — | 无 |
| `markdownBody` | String | TEXT | 是 | — | 无 |
| `allowedToolsJson` | String | TEXT | 是 | — | `"[]"` |
| `isBuiltin` | Boolean | INTEGER | 是 | — | `true` |
| `enabled` | Boolean | INTEGER | 是 | — | `true` |

**表约束**：主键 `PRIMARY KEY(id)`；非空列受 `NOT NULL` 约束；索引：slashCmd 索引、enabled 索引；外键：无数据库外键（按 sessionId 逻辑关联，不随会话级联删除）。

**6.3.5 tool_decision_cache（主键 `cacheKey`）**

**表说明**：决策缓存表：按缓存键保存意图哈希、上下文签名、只读工具计划摘要、命中次数与过期时间。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `cacheKey` | String | TEXT | 是 | 是 | 无 |
| `intentHash` | String | TEXT | 是 | — | 无 |
| `contextSignature` | String | TEXT | 是 | — | 无 |
| `toolPlanSummary` | String | TEXT | 是 | — | 无 |
| `hitCount` | Int | INTEGER | 是 | — | 无 |
| `expiresAt` | Long | INTEGER | 是 | — | 无 |

**表约束**：主键 `PRIMARY KEY(cacheKey)`；非空列受 `NOT NULL` 约束；索引：expiresAt 索引；外键：无数据库外键（按 sessionId 逻辑关联，不随会话级联删除）。

**6.3.6 approval_records（主键 `approvalId`）**

**表说明**：审批记录表：按审批编号一次性保存风险级别、前后台标记、预览标题/详情及最终裁决与裁决时间；随会话级联删除。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `approvalId` | String | TEXT | 是 | 是 | 无 |
| `sessionId` | String | TEXT | 是 | — | 无 |
| `riskLevel` | String | TEXT | 是 | — | 无 |
| `foreground` | Boolean | INTEGER | 是 | — | 无 |
| `previewTitle` | String | TEXT | 是 | — | 无 |
| `previewDetail` | String | TEXT | 是 | — | 无 |
| `decision` | String? | TEXT | 否 | — | `null` |
| `createdAt` | Long | INTEGER | 是 | — | 无 |
| `resolvedAt` | Long? | INTEGER | 否 | — | `null` |

**表约束**：主键 `PRIMARY KEY(approvalId)`；非空列受 `NOT NULL` 约束；索引：sessionId 索引、createdAt 索引、decision 索引；外键：sessionId → sessions(id)，ON DELETE CASCADE。

**6.3.7 model_profiles（主键 `id`）**

**表说明**：模型配置表：保存模型方案名称、预设标识、接口地址、模型 ID、上下文窗口轮数与激活标记；API Key 不在本表，另由 EncryptedKeyStore 加密保存。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `id` | String | TEXT | 是 | 是 | 无 |
| `name` | String | TEXT | 是 | — | 无 |
| `presetId` | String | TEXT | 是 | — | 无 |
| `baseUrl` | String | TEXT | 是 | — | 无 |
| `modelId` | String | TEXT | 是 | — | 无 |
| `maxContextTurns` | Int | INTEGER | 是 | — | `12` |
| `isActive` | Boolean | INTEGER | 是 | — | `false` |
| `updatedAt` | Long | INTEGER | 是 | — | 无 |

**表约束**：主键 `PRIMARY KEY(id)`；非空列受 `NOT NULL` 约束；索引：isActive 索引；外键：无数据库外键（按 sessionId 逻辑关联，不随会话级联删除）。

**6.3.8 app_settings（主键 `key`）**

**表说明**：应用设置表：Room v3 新增的通用键值配置表，保存安全策略、审批配置等 JSON 值及更新时间。　**表结构**：

| 列名 | Kotlin 类型 | SQLite 类型 | 非空 | 主键 | Kotlin 默认值 |
| --- | --- | --- | --- | --- | --- |
| `key` |  | TEXT | 是 | 是 | 无 |
| `valueJson` |  | TEXT | 是 | — | 无 |
| `updatedAt` | Long | INTEGER | 是 | — | 无 |

**表约束**：主键 `PRIMARY KEY(key)`；非空列受 `NOT NULL` 约束；索引：无额外二级索引；外键：无数据库外键（按 sessionId 逻辑关联，不随会话级联删除）。

## 6.4 数据事务、版本迁移与恢复边界

**事务与一致性**：文件或权限变更前，网关先采集 `beforeStateJson` 与回滚动作并写入 `PENDING` 快照；执行后用条件更新或事务更新快照状态。审批请求在弹出确认卡前先调用 `approvalStore.save` 落库，超时或取消在 `NonCancellable` 的 `finally` 块中完成 `resolve`，保证应用异常退出后不会在数据库里留下永远“待审批”的记录。应用启动时 `recoverInterrupted()` 会清理上一进程遗留的未决审批。

**无损迁移**：数据库由 v1（6 表）→ v2（新增 `model_profiles`，7 表）→ v3（新增 `app_settings` 及表结构调整，8 表）逐级迁移，已移除早期 `fallbackToDestructiveMigration()` 破坏性清库回退。`PersistenceDatabaseTest`（7 项）验证旧表数据保留、外键级联、关闭重开持久化、审批只裁决一次和未知降级保护。

**留存差异**：删除会话会按外键级联删除 `chat_messages` 和 `approval_records`，但不会删除 `audit_snapshots`。这是有意设计——运维审计不能因为清理聊天窗口而消失。代价是快照表中的 `sessionId` 在会话删除后成为历史编号，界面查询时需允许会话标题不可回读的情况。

# 第 7 章 目标软件核心类及软件构架设计

本章给出总体分层架构，并按敏捷“接口设计文档”模板规范外部模型接口、Shizuku AIDL 接口与内部工具接口，补齐接口地址、请求/响应类型、参数表、状态码和示例。

## 7.1 软件架构与分层包设计

![图 7-1 双模块分层包图](uml/06_双模块分层包图.png)

图 7-1 工程包图：`:core` 纯 JVM 领域层与 `:app` Android 宿主层（来源：StarUML 工程）

工程划分为两个 Gradle 模块：`:core` 不依赖 Android SDK，包含领域模型、智能体循环、工具契约、安全门控和资源仲裁，可在普通电脑上秒级运行 JVM 测试；`:app` 负责 Compose 界面、Room 持久化、Shizuku 守护连接、前台服务和悬浮窗。`AppContainer` 在应用启动时完成依赖装配，把真机 `ShizukuChannel` 注入同一个网关；单元测试则把 `MockShizukuChannel` 和内存仓储注入网关。这体现了依赖倒置原则——上层策略依赖接口而非 Binder 实现。

## 7.2 接口设计简介与接口总览

**目的**：统一模型服务、跨进程守护服务与内部工具三类接口的输入输出、参数约束和错误表达，使调用方不依赖字符串猜测结果。**范围**：覆盖 LLM Chat Completions 接口、`IPrivilegedDaemon.aidl` 全部 14 个方法、`PrivilegedChannel` 内部抽象与 19 项 `AgentTool` 业务工具。项目并非 Web 后端服务，因此“接口地址”在本报告中对应 HTTP 端点、AIDL 方法签名或内部工具注册名。

| 接口层 | 载体与地址/标识 | 请求数据格式 | 响应数据格式 | 数量 |
| --- | --- | --- | --- | --- |
| 外部模型推理接口 | `POST {baseUrl}/chat/completions`（OpenAI 兼容） | `application/json`，`stream=true`，带 `tools` | SSE 流式增量 JSON（文本 delta 与 `tool_calls`） | 1 组端点 + 连通性探针 |
| 特权守护跨进程接口 | Binder AIDL：`io.github.jiangyulin1.dsonandr.IPrivilegedDaemon` | AIDL 基本类型参数（String/long/int/boolean） | String（统一 JSON 信封）/ boolean / void | 14 个方法 |
| 内部设备抽象接口 | Kotlin `PrivilegedChannel`（被网关调用） | 结构化 Kotlin 参数 | `ToolResult`（`ok/errorCode/message/snapshotId/truncated`） | 一组挂起/同步方法 |
| 智能体业务工具接口 | `AgentTool` 注册名（如 `file_patch_apply`） | JSON Schema 对象参数 | 统一 JSON 工具回执，回填 `role="tool"` 消息 | 19 项业务工具 |

## 7.3 外部模型服务接口契约（LLM API）

**接口地址**：`POST https://api.deepseek.com/chat/completions`（示例，亦支持用户自定义 OpenAI 兼容地址）。
**接口描述**：发送系统/用户/工具消息与工具 Schema，要求模型流式返回自然语言回复或结构化工具调用；若重定向目标主机变化，客户端不得把 `Authorization` 密钥转发给新主机。
**请求数据类型**：`application/json;charset=UTF-8`；**响应数据类型**：`text/event-stream`（SSE，单行 `data: {...}`，结束标记 `data: [DONE]`）。

请求示例：

```json
{
  "model": "deepseek-flash",
  "stream": true,
  "messages": [
    {"role": "system", "content": "你是 Android 运维助手，遵守安全工具边界。"},
    {"role": "user", "content": "读取 /sdcard/Download/demo.conf 并把 max_retries 改为 5"}
  ],
  "tools": [{"type": "function", "function": {"name": "file_read_text", "parameters": {"type": "object"}}}]
}
```

| 请求参数名称 | 参数说明 | 位置/类型 | 必须 | 数据类型与约束 |
| --- | --- | --- | --- | --- |
| `Authorization` | Bearer 鉴权令牌 | Header | 是 | `string`，格式 `Bearer <API_KEY>`，经 Keystore 加密读取 |
| `model` | 模型标识 | Body | 是 | `string`，由激活的 `model_profiles` 提供 |
| `messages` | 对话消息数组 | Body | 是 | `array`，元素含 `role`、`content`，工具消息另带 `tool_call_id` |
| `tools` | 可用工具定义 | Body | 否 | `array`，只暴露当前角色允许的工具子集 |
| `stream` | 是否流式输出 | Body | 否 | `boolean`，默认 `true` |

| 响应/异常状态 | 触发场景 | 客户端处理 |
| --- | --- | --- |
| HTTP 200 + SSE 事件 | 正常文本或 `tool_calls` 增量 | 聚合工具调用 JSON 参数片段，完成后交给 `ToolExecutionGateway` |
| HTTP 401 / 403 | 密钥无效或权限不足 | 返回模型连接错误提示，不自动重试写入，不泄露完整 Key |
| HTTP 429 / 5xx 或超时 | 限流、服务异常或网络不可达 | 流式读取中断并保留已收文本，提示检查网络/额度与模型地址 |
| 非法 JSON 或非对象 `arguments` | 模型输出格式不合规 | 网关返回 `ERR_INVALID_ARGS`，不进入设备执行阶段 |

响应数据统一封装思路：SSE 中的 `choices[].delta.content` 作为文本追加，聚合后的 `tool_calls[].function` 映射为 `LlmToolCall(id, name, argumentsJson)`；进入内部网关后再转换为统一的 `ToolResult`（字段含 `ok: Boolean`、`errorCode: String?`、`message: String`、`snapshotId: String?`、`truncated: Boolean`）。

## 7.4 Shizuku AIDL 与设备通道接口契约

`IPrivilegedDaemon` 通过 Shizuku `UserService`（`daemon = true`）运行在独立特权进程中。除 `injectTap`、`injectSwipe`、`injectKeyEvent`、`injectTextViaClipboard` 返回 `boolean` 和 `abortActiveOperations` 返回 `void` 外，其余查询与写入方法返回 JSON 字符串，统一反序列化为 `ShellResult`（含 `ok`、`exitCode`、`stdout`、`stderr`、`timedOut`、`errorCode`）。参数约束由 `execCommandJson` 中的 `timeoutMs.coerceIn(100L, 60_000L)` 和 `maxOutputBytes.coerceIn(1024, 131_072)` 等代码强制执行。

全部 14 个 AIDL 方法清单如下：

**表 7-2 IPrivilegedDaemon 全部 14 个 AIDL 接口**
| 方法名 | 接口描述 | 请求参数 | 返回类型/内容 |
| --- | --- | --- | --- |
| `probeIdentity` | 探测守护进程真实运行身份 | 无参数 | `String` |
| `resolvePathJson` | 解析目标路径为规范化绝对路径，识别符号链接 | `path: String` | `String` |
| `inspectPathJson` | 检查路径元信息、大小、哈希，可选内容与递归统计 | `path: String`；`includeContent: boolean`；`recursive: boolean` | `String` |
| `execCommandJson` | 在 shell UID 下执行命令并限时读取输出 | `command: String`；`timeoutMs: long`；`maxOutputBytes: int` | `String` |
| `listDirectoryJson` | 列出目录条目，可限制条数并按体积排序 | `path: String`；`maxEntries: int`；`sortBySize: boolean` | `String` |
| `dumpUiTreeJson` | 读取前台窗口控件树 XML | `includeBase64Preview: boolean` | `String` |
| `injectTap` | 注入坐标点击事件 | `x: int`；`y: int` | `boolean` |
| `injectSwipe` | 注入滑动手势 | `x1: int`；`y1: int`；`x2: int`；`y2: int`；`durationMs: int` | `boolean` |
| `injectKeyEvent` | 注入按键事件（如返回键、粘贴键） | `keyCode: int` | `boolean` |
| `injectTextViaClipboard` | 借助剪贴板与粘贴按键注入中文文本 | `text: String` | `boolean` |
| `installApkJson` | 通过 pm install 安装指定 APK | `apkPath: String`；`grantRuntimePerms: boolean` | `String` |
| `writeFileWithBackupJson` | 备份目标文件后写入新内容 | `targetPath: String`；`newContentUtf8: String`；`backupPath: String` | `String` |
| `writeFileWithBackupCheckedJson` | 核对预期版本（revision）后备份并原子写入 | `targetPath: String`；`newContentUtf8: String`；`backupPath: String`；`expectedRevision: String` | `String` |
| `abortActiveOperations` | 终止当前守护内全部活动子进程，配合全局急停 | 无参数 | `void` |

以“带回读版本核验的原子写文件”为例，按接口模板给出完整规约：

| 规约项 | 内容 |
| --- | --- |
| 接口标识与签名 | `writeFileWithBackupCheckedJson(targetPath, newContentUtf8, backupPath, expectedRevision): String`（AIDL）/ `PrivilegedChannel` 同名封装 |
| 接口描述 | 在 `fileMutationLock` 内核对目标路径、当前文件版本与急停纪元号，先复制 `.bak` 备份，再写临时文件并原子重命名替换 |
| 请求/响应类型 | 4 个 `String` 参数（UTF-8）→ `String`（JSON 格式的 `ShellResult`） |
| 请求参数表 | `targetPath`（String，必填，目标绝对路径）；`newContentUtf8`（String，必填，UTF-8 ≤ 65,536 字节）；`backupPath`（String，必填，备份路径）；`expectedRevision`（String，必填，预览阶段采集的版本哈希/标识） |
| 响应状态 | `ok=true, exitCode=0`：备份与替换成功；`ok=false` 且 `errorCode` 指示版本/策略校验失败：拒绝写入；异常捕获返回 `ERR_SHELL_EXCEPTION` |
| 请求示例（参数 JSON 视图） | `{"targetPath":"/storage/emulated/0/Download/demo.conf","newContentUtf8":"max_retries=5\n","backupPath":"/storage/emulated/0/Download/demo.conf.bak","expectedRevision":"<sha256/revision>"}` |
| 响应示例 | `{"ok":true,"exitCode":0,"stdout":"{\"path\":\"...\",\"backup\":\"...\"}","stderr":"","timedOut":false}` |

## 7.5 结构化 AgentTool 接口与统一错误码

19 项业务工具均实现 `AgentTool`：`name` 为工具注册名，`riskLevel` 为固有风险等级，`lockKind` 为所需资源锁，`schema` 给出模型可见参数 JSON Schema，`extractTargetEntity` 提取风险判断目标，`execute` 通过 `PrivilegedChannel` 真正执行。主控额外持有 `delegate_subagents` 与 `load_skill` 两个编排工具，不计入 19 项业务工具。

**表 7-3 19 项业务工具接口契约**
| 工具注册名 | 领域分类 | 基础风险 | 资源锁 | 参数（必填/可选:类型） | 功能说明 |
| --- | --- | --- | --- | --- | --- |
| `file_list` | 文件与存储 | LOW | `NONE` | path(必填:Str)；sort_by(可选:Str)；limit(可选:Int) | 列出指定目录条目与字节大小，支持 /sdcard/Android/data（禁止访问 /data/data） |
| `file_stat_storage` | 文件与存储 | LOW | `NONE` | root_path(必填:Str)；top_n(可选:Int) | 统计指定目录下占用空间最大的前 N 个子目录或文件 |
| `file_read_text` | 文件与存储 | LOW | `NONE` | path(必填:Str)；max_bytes(可选:Int) | 读取指定配置文件或文本文件内容（上限 64 KiB） |
| `file_patch_apply` | 文件与存储 | HIGH | `PACKAGE_WRITE` | path(必填:Str)；new_content(必填:Str)；diff_summary(可选:Str) | 写回修改后的配置文件内容，执行前自动创建 .bak 备份并需 Diff 确认 |
| `file_delete` | 文件与存储 | HIGH | `PACKAGE_WRITE` | path(必填:Str) | 删除指定缓存文件或目录；默认高危确认，始终核对实际目标与完整清单 |
| `app_perm_inspect` | 应用权限 | LOW | `NONE` | package_name(必填:Str) | 读取指定包名的运行时危险权限与 AppOps 隐私权限状态 |
| `app_perm_set` | 应用权限 | MEDIUM | `PACKAGE_WRITE` | package_name(必填:Str)；permission(必填:Str)；grant(必填:Bool) | 授予或撤销应用运行时权限（写入前采集快照支持回滚） |
| `app_op_set` | 应用权限 | MEDIUM | `PACKAGE_WRITE` | package_name(必填:Str)；op(必填:Str)；mode(必填:Str) | 设置应用 AppOps 隐蔽权限模式（如 READ_CLIPBOARD、RUN_IN_BACKGROUND） |
| `app_toggle_enabled` | 应用权限 | MEDIUM | `PACKAGE_WRITE` | package_name(必填:Str)；enabled(必填:Bool) | 冻结或解冻非系统核心应用 |
| `debug_read_logcat` | 诊断调试 | LOW | `NONE` | package_name(可选:Str)；min_level(可选:Str)；lines(可选:Int) | 按包名和日志级别抓取最近 logcat 输出 |
| `debug_top_activity` | 诊断调试 | LOW | `NONE` | 无业务参数（或经协议封装） | 查询当前前台 Activity 组件名与焦点窗口 |
| `debug_meminfo` | 诊断调试 | LOW | `NONE` | package_name(必填:Str) | 查询目标应用内存占用详情 |
| `ui_launch_app` | 界面操作 | LOW | `UI_SCREEN` | package_name(必填:Str) | 通过 Shizuku 启动指定应用主界面 |
| `ui_read_screen` | 界面操作 | LOW | `UI_SCREEN` | include_preview(可选:Bool) | 纯 Shizuku 读取当前屏幕编号控件树（自动脱敏密码字段） |
| `ui_tap` | 界面操作 | LOW | `UI_SCREEN` | x(必填:Int)；y(必填:Int) | 按坐标注入模拟点击事件（需要 HyperOS 开启 USB调试-安全设置） |
| `ui_input` | 界面操作 | LOW | `UI_SCREEN` | text(必填:Str) | 向当前焦点输入文本（密码/验证码界面禁止调用） |
| `ui_gesture_key` | 界面操作 | LOW | `UI_SCREEN` | action(必填:Str) | 执行屏幕滑动或系统返回/主页按键 |
| `pkg_download_install` | 安装部署 | HIGH | `PACKAGE_WRITE` | apk_path(必填:Str)；auto_grant_perms(可选:Bool) | 安装本地或已下载的 APK 安装包，并在安装后检查权限状态 |
| `shizuku_raw_shell` | 受限命令 | HIGH | `NONE` | command(必填:Str)；timeout_ms(可选:Int) | 校验后执行单条诊断命令；常见写命令转入结构化工具审批。不支持解释器、组合命令或重定向，UTF-8 <= 2048 字节，始终逐条确认 |

统一错误码表（部分核心项）：`ERR_UNKNOWN_TOOL`（工具未注册）、`ERR_INVALID_ARGS`（参数非 JSON 对象或缺少必填项）、`ERR_RAW_COMMAND_POLICY`（命中受限命令语法策略）、`ERR_SAFETY_BLOCKED_BLACKLIST` / `ERR_SAFETY_BLOCKED_PATH`（黑名单或路径规范化失败）、`ERR_SAFETY_SENSITIVE_UI` / `ERR_SAFETY_USER_DENIED`（敏感界面交还 / 用户拒绝或超时）、`ERR_UI_DUMP_FAILED` / `ERR_UI_CHANGED`（无法读屏或审批后屏幕变化）、`ERR_TARGET_CHANGED`（审批后文件版本变化）、`ERR_CMD_TIMEOUT`（守护命令超时）、`ERR_OUTCOME_UNKNOWN`（命令返回但状态未核实）、`ERR_SHIZUKU_NOT_READY`（通道未就绪）。

# 第 8 章 界面设计与实现

本章按敏捷“产品功能设计”模板展开：先说明功能与交互，再按界面图中的具体区域和位置逐项列出组成元素，最后对照需求验收条件给出验证依据。除原有源码示意图外，本章补入终版真机录屏中的实际画面，避免只用示意画冒充实机效果。

## 8.1 设计原则与全局信息架构

界面设计遵循四条原则：自然语言优先（不要求用户记 Shell 命令）、风险透明（写入前展示真实目标与新旧差异）、不打断并行任务（后台审批走角标与通知而非抢占弹窗）、现场可接管（跨应用执行时控制按钮跟随悬浮条出现在当前屏幕）。全局信息架构分为四层：顶部状态栏与设置入口、左侧并发会话抽屉、中部消息流（Markdown 文本、子任务折叠面板、工具轨迹卡、审批确认卡）、底部胶囊输入栏（`+` 引用/技能面板、文本框、发送/停止按钮）。

## 8.2 首页、存储体检与核心交互区域分解

真机终版演示画面显示，应用采用浅色卡片与圆角胶囊输入框，顶部仅保留抽屉按钮、当前模型名称（如 `deepseek-flash`）和新建会话按钮。用户输入中文自然语言后，助手把多次工具调用折叠为一条可展开的手机协助记录，完成后给出中文结论。

![图 8-1 真机画面：自然语言存储体检与工具明细](figures/device-storage.png)

图 8-1 真机实测画面（左：手机实屏；右：录制说明）——7 步存储体检与折叠执行明细

| 区域位置 | 界面元素（组件） | 展示内容与交互行为 |
| --- | --- | --- |
| 顶部左侧/中部 | 抽屉图标、模型下拉标签 | 点击抽屉查看并行会话状态和红点角标；标签显示当前激活模型 |
| 消息流上部 | 用户气泡 | 显示用户原始中文指令，完整保留目标语义 |
| 消息流中部 | 工具执行状态与折叠明细 | 执行中显示“正在修改/读取…”；完成后折叠为可点击明细，核对每次工具名与参数 |
| 消息流下部 | Markdown 结果正文 | 输出通俗中文结论、目录占用和清理建议，不泄露未执行的虚假成功 |
| 底部胶囊栏 | `+` 按钮、输入框、停止按钮 | `+` 打开“引用应用/选择文件/快捷技能”；运行中停止按钮触发取消，急停影响全局活动任务 |

## 8.3 双配置窗口与配置改写确认卡

双配置窗口分别承担通道自举和模型/安全策略配置。窗口 A（Shizuku）显示未安装、服务未运行、待授权、绑定中、已就绪五态，提供请求授权、执行通道自检（UID 探针）和保活自举入口；`bootstrapKeepAlive()` 利用已获 UID 2000 权限执行电池白名单、`RUN_ANY_IN_BACKGROUND` 以及 `SYSTEM_ALERT_WINDOW allow`（悬浮接管条前提）。窗口 B（模型与安全）提供预设服务商（DeepSeek、硅基流动、OpenRouter、Ollama 等）和自定义 Base URL、模型 ID、API Key（脱敏显示、Keystore 加密保存）、测试连接、完全授权开关与风险告知弹窗。

![图 8-2 真机画面：配置改写确认卡与 Diff 预览](figures/device-diff.png)

图 8-2 真机实测画面——“需要你的确认 · 修改配置文件”卡片

| 确认卡区域（自上而下） | 组成元素 | 功能与对应验收条件 |
| --- | --- | --- |
| 标题行 | “需要你的确认” + 操作类型 | 明确当前是写配置而非普通对话 |
| 风险与倒计时行 | `风险：高`、剩余秒数提示 | 对应 HIGH 风险强制确认与 30 秒超时自动拒绝（US-010） |
| 目标说明区 | 完整目标路径 `/storage/emulated/0/Download/demo.conf` 与动作描述 | 防止同名文件混淆（US-009 / R3） |
| 可展开技术详情 | “查看技术详情 >” → 参数与 Diff 差异 | 用户能看到旧值 `3` 与新值 `5`，而非模型口头总结 |
| 决策按钮区 | 左侧“暂不执行”（描边），右侧“确认执行”（蓝色实心） | 分别触发拒绝与允许一次；按钮不直接在 UI 层写文件，而是回传审批决定 |

## 8.4 四态悬浮接管条与 UI 验收对照

跨应用操作时，聊天页已不在前台，控制入口通过 `WindowManager` 添加 `TYPE_APPLICATION_OVERLAY` 悬浮条显示在顶部安全区下方。悬浮条区分四种状态：琥珀色/进行推进、暂停纠偏、异常无法推进、绿色完成（完成延时后自动收起）。视频中，助手打开小米计算器后发现屏幕已有残留算式，没有盲目连点；用户在悬浮条触发暂停纠偏，随后按纠偏步骤得出 `7 + 8 = 15`，状态变绿并自动收起。遇到密码或验证码输入框则由 `UiSafetyGuard` 判定敏感并交还人工，与手动暂停是两个不同分支。

| 需求验收条件 | UI 提供的结果 | 真机/自动化证据 |
| --- | --- | --- |
| 服务未运行与未授权可区分 | 配置页四/五态状态卡与对应引导按钮 | `ShizukuChannel` 状态机代码；历史真机配置记录 |
| 写入前看到目标、风险、差异与倒计时 | 确认卡展示路径、风险级别、技术详情折叠与倒计时 | 图 8-2 真机截图；`SafetyIntegrationTest` |
| 后台任务审批不抢占前台屏幕 | 会话抽屉红点 + `WAITING_APPROVAL` + 系统通知直达 | `ApprovalNotificationTest`、`SessionPersistenceTest` |
| 跨应用操作可暂停、纠偏与全局停止 | 四态悬浮条持续显示在目标应用之上 | 图 8-3 与终版演示视频第 4 段 |

![图 8-3 真机画面：跨应用计算器与悬浮控制条](figures/device-overlay.png)

图 8-3 真机实测画面——跨应用暂停纠偏后得出 `7 + 8 = 15`

# 第 9 章 主程序设计与实现

本章从入口 Activity 到智能体循环、工具网关、Shizuku 守护和 Room 仓储逐层说明编码实现，并给出经过源码核对的核心 Kotlin 代码片段。

## 9.1 主程序执行链路

`MainActivity` 加载 Compose 主界面，界面状态由应用级的 `ConsoleUiStateHolder` 订阅协调器事件维护，避免旋转或 Activity 重建丢失进行中的流式文本。用户点击发送后，`AgentRuntimeCoordinator.submitPrompt` 找到或创建会话 Job，取消同一会话旧作业（保证同一会话内不自我踩踏），准备 `AgentRunEnv`（含审批回调、前台状态回调和会话豁免集合），进入 `AgentCore` 推理循环。模型每返回一次工具调用，网关返回结构化结果并追加为 `role="tool"` 的消息，直到模型输出纯文本答复或达到最大轮数上限。

## 9.2 核心编码实现一：执行网关的锁内复核与结果核验

`ToolExecutionGateway.runCheckedCall` 是防止“模型幻觉写入”的关键代码。它先解析 JSON 参数并对 `shizuku_raw_shell` 做 `RawShellPolicy` 白名单语法检查（部分受限命令直接翻译为结构化工具调用）；对文件路径先调用 `channel.resolvePathJson` 规范化绝对路径并复查黑名单。随后在 `arbitrator.withResourceLock` 内完成准备快照、审批、审批后版本复核和真实执行。

```kotlin
// ToolExecutionGateway.kt（节选自锁内复核段，保留关键调用关系）
if (screen != null) {
    val current = channel.dumpUiTreeJson()
    if (!current.ok || UiSafetyGuard.fingerprint(current) != UiSafetyGuard.fingerprint(screen)) {
        safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.REJECTED)
        return@withResourceLock ToolResult(false, "ERR_UI_CHANGED", "界面已变化，已停止本次输入，请重新核对目标")
    }
}
if (!audit.unchanged(prepared)) {
    safetyGate.markSnapshotOutcome(snapshotId, AuditStatus.REJECTED)
    return@withResourceLock ToolResult(false, "ERR_TARGET_CHANGED", "审批期间目标状态已变化，请重新核对真实变更预览")
}
executionStarted = true
val raw = try { tool.execute(prepared.arguments, channel) }
    finally { if (mutating) withContext(NonCancellable) { contextAssembler.endMutation() } }
val verified = raw.ok && when {
    plan != null -> audit.matchesExpected(plan)
    tool.name == "file_delete" -> channel.inspectPathJson(requireNotNull(target)).let { it.ok && !it.exists }
    else -> true
}
safetyGate.markSnapshotOutcome(snapshotId, if (verified) AuditStatus.APPLIED else AuditStatus.UNKNOWN, ...)
```

这段代码体现了三个编码细节：第一，用 `NonCancellable` 保证协程取消时也能结束缓存失效代际计数；第二，删除操作成功不以命令退出码 0 为唯一依据，还要确认目标路径已不存在；第三，异常或取消发生时根据 `executionStarted` 区分写入未开始（`FAILED`）与写入已发出但结果不可证实（`UNKNOWN`），不会把后者谎报成“未修改”。

## 9.3 核心编码实现二：Shizuku 管道防阻塞与原子写急停

初版 `runShell` 先 `waitFor` 再读取 stdout/stderr，当命令输出超过管道缓冲区时，子进程因管道写满无法退出，父进程因等待退出不读管道，形成互等。许修华在 PR #20 中改为两个守护线程持续排空两条流、仅保留字节上限内的内容，并用线程安全集合保存全部活动进程。后续合入代码还加入 `abortEpoch` 纪元号，保护原子文件写入不被急停打断后半途落盘。

```kotlin
// ShizukuUserService.kt（节选自 runShell 与 abortActiveOperations）
private val activeProcesses = ConcurrentHashMap.newKeySet<java.lang.Process>()
private val abortEpoch = java.util.concurrent.atomic.AtomicLong()

override fun abortActiveOperations() {
    abortEpoch.incrementAndGet()
    activeProcesses.forEach { proc -> runCatching { proc.destroyForcibly() } }
}

val started = ProcessBuilder("/system/bin/sh", "-c", command).start()
proc = started
activeProcesses.add(started)
val stdout = AtomicReference(ByteArray(0))
val stderr = AtomicReference(ByteArray(0))
val readFailure = AtomicReference<Throwable?>(null)
val stdoutReader = readOutputAsync(started.inputStream, maxOutputBytes, "stdout", stdout, readFailure)
val stderrReader = readOutputAsync(started.errorStream, maxOutputBytes / 2, "stderr", stderr, readFailure)
val finished = started.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
// 超时分支：destroyForcibly + 关闭流 + join 读取线程；正常分支：join 后检查 readFailure
// 原子写入中另有两处 check(epoch == abortEpoch.get())，位于写临时文件前后
```

`injectTextViaClipboard` 在 Android 16 上通过主进程剪贴板写入文本并发送粘贴按键，解决了早期模拟输入无法可靠输入中文的问题。路径解析与受限命令参数则使用 `ShellArguments.path` / `ShellArguments.quote` 做单引号安全转义，阻断 Shell 拼接注入。

## 9.4 核心编码实现三：审批持久化、父子调度与幂等裁决

审批持久化接口 `RoomApprovalRecordStore.resolve` 把并发控制下沉到 SQL 条件更新：`WHERE approvalId = :id AND decision IS NULL` 使同一审批只能被裁决一次，更新行数不为 1 时抛出明确异常并由上层兜底。`PendingApprovalQueue` 按 `sessionId` 路由前后台展示，通知点击携带精确 `approvalId`，避免把会话 A 的确认误用于会话 B。

父子智能体调度中，`handleDelegateSubAgents` 解析 `tasks` 数组后，在 `coroutineScope` 内对每个任务启动 `async`：校验角色枚举（`storage_inspector`、`permission_auditor`、`debug_diagnoser`、`ui_automator`、`package_ops`，未知角色回退诊断角色），通过 `buildSubAgent(role)` 构造带受限工具集的子智能体并在独立 UUID 上下文中执行，最终由主控收集各分支结果生成汇总文本。写操作会使只读决策缓存代际失效（`beginMutation/endMutation`），只读观测仅在白名单与短 TTL 内复用。

## 9.5 编码规范与异常处理约定

工程统一使用包名级 Kotlin 代码风格：类名大驼峰、函数与属性小驼峰、常量与枚举值大写下划线；类与接口添加 KDoc 说明边界；公开函数参数不可变（`val`），可变集合仅内部持有（如 `ConcurrentHashMap.newKeySet`）。错误处理采用“可预期失败返回 `ToolResult`/`ShellResult` 错误码、协程取消重抛 `CancellationException`、不可恢复异常兜底并记录审计”的三层策略，不向 UI 抛出未包装堆栈，也不把堆栈原文直接作为给模型的指令。

# 第 10 章 功能实现列表

本章按用户任务列出已实现功能、代码入口、验证证据与适用边界，并按要求单独一行列出“智能体功能”。

## 10.1 功能实现总表

| 功能模块 | 实现方式与代码入口 | 验证依据与适用边界 |
| --- | --- | --- |
| **智能体功能** | 主控 `CoordinatorAgent` 解析模型工具调用，通过 `delegate_subagents` 派生存储/权限/诊断/界面/包管理 5 类子智能体，汇总结果；支持 `load_skill` 按需加载技能与只读计划缓存 | `CoordinatorAgentTest`（4 项，含复合委派、空草稿会话唯一与删除不增生）、`ContextAssemblerTest`、`DecisionCacheTest`；预设脚本模型验证程序编排正确，不等于任意中文指令准确率 |
| 自然语言对话与历史 | OpenAI 兼容 SSE 流式回复、Markdown 渲染、Room 持久化会话与消息 | 真机日常对话记录与视频；`SessionPersistenceTest`（3 项）。真实回复质量依赖外部模型服务 |
| `@` 实体与 `/` 技能引用 | 选择应用/目录生成结构化引用，Skill 按需注入，未命中技能只占摘要 | `BlackboxContractTest` 中的 `@app/@path` 注入测试；`ContextAssemblerTest` |
| 存储巡检与安全清理 | `file_list`、`file_stat_storage`、`file_read_text`、`file_delete`，支持 `/sdcard/Android/data` 探测 | 真机视频 7 步只读体检；删除需高危确认与完整清单，普通授权下不静默删除 |
| 权限与 AppOps 治理回滚 | `app_perm_inspect`、`app_perm_set`、`app_op_set`、`app_toggle_enabled` 与快照恢复 | `SafetyIntegrationTest` 权限/启用状态恢复测试；回滚前重查当前状态与备份 |
| 诊断与界面自动化 | `debug_read_logcat`、`debug_top_activity`、`debug_meminfo` 与 `ui_*` 工具、四态悬浮条 | 真机视频跨应用计算器与悬浮条；敏感页面自动阻断；受 Android 版本和厂商安全设置影响 |
| 配置改写与安装部署 | `file_patch_apply`（`.bak` + 版本核验）、`pkg_download_install`（本地 APK 安装与权限巡检）、受限 `shizuku_raw_shell` | `FilePreviewAndRecoveryTest`、`ToolBoundaryTest`；配置改写撤销已在终版视频验证；任意下载源与安装后全自动巡检不作超额承诺 |

## 10.2 工具统计口径与已知边界

内置业务工具共 19 项：文件与存储 5 项、应用权限 4 项、诊断 3 项、界面操作 5 项、安装部署与受限命令 2 项（`pkg_download_install`、`shizuku_raw_shell`）。`delegate_subagents` 与 `load_skill` 属于主控调度元工具，单独统计。`ui_tap` 等工具在 `BuiltinToolCatalog` 中基础风险等级标为 `LOW`，但网关会在执行前调用 `UiSafetyGuard.assess` 检查控件文本与目标性质，命中破坏性按钮或未知风险点击时通过 `riskOverride = HIGH` 和 `forceConfirmation = true` 升级为高危确认；这是“静态基础风险 + 动态界面风险”的合理叠加，不是遗漏审批。

# 第 11 章 软件测试与优化

本章按敏捷“白盒黑盒测试文档”模板完整展开：被测模块介绍 → 程序流程图 → 编号流图 → 环形复杂度 → 独立路径基集合 → 条件组合覆盖 → 独立路径测试实例 → 黑盒功能与有效/无效等价类划分及测试用例，随后给出智能体决策验证、CI 79 项结果与真机验收。

## 11.1 测试策略、环境与方法

测试分三层：第一层为纯 JVM 单元/组件测试（`:core`，脚本模型 `LlmClient` + `MockShizukuChannel` + 内存/假时钟仓储），验证确定性分支与参数；第二层为 Android 本地 JVM/Robolectric/Room 测试（`:app`，覆盖数据库迁移重开、密钥隔离、路径检查与控件树解析）；第三层为 Xiaomi 15 真机验收（模型真实接口 + Shizuku 真守护 + 系统应用交互）。此外，`tools/` 下 9 项 Python 脚本测试校验数据库 Schema、APK 包体与发行签名流水线（不计入 79 项 JUnit）。

## 11.2 白盒测试：被测模块、程序流程图与流图

**被测模块**：`DefaultSafetyGate.evaluate(tool, invocation, context, beforeStateJson, rollbackActionJson)`（`core/.../safety/SafetyGate.kt`）。该函数是确定性风险裁决核心，输入工具定义、调用参数与风险覆盖值、会话门控上下文和变更前快照，输出 `HardBlock`、`SensitiveHandoff`、`AutoAllow`、`AllowWithSnapshot`、`ConfirmRequired` 五类 `GateDecision`。与旧版文档简图不同，当前实现会在所有非 LOW 分支先保存 `PENDING` 审计快照，再判断是否满足完全授权或会话豁免条件。

**程序流程图**（按源码 7 个实际 `return` 出口绘制，菱形判断均标注分支）：

> 程序流程图（与源码 7 个 `return` 出口一一对应）：开始读取配置与风险 → [黑名单?] 是→`HardBlock` / 否→[敏感界面?] 是→`SensitiveHandoff` / 否→[LOW 风险?] 是→[只读自动放行?] 是→`AutoAllow`、否→只读 `ConfirmRequired`；非 LOW 分支→保存 `PENDING` 快照→[完全授权?] 是→`AllowWithSnapshot`、否→[MEDIUM 会话豁免?] 是→`AllowWithSnapshot`、否→`ConfirmRequired`。

**编号流图（CFG）**：将上述语句归并为 16 个基本块节点（N=16），6 个复合判断节点编号为 2、4、6、7、11、13；边表示控制转移（E=21），公共汇合节点为 16。

![图 11-2 DefaultSafetyGate 编号控制流图](figures/cfg-safetygate.png)

图 11-2 DefaultSafetyGate 编号控制流图（1～16 对应节点表，箭头为 21 条控制转移边）

| 节点编号 | 程序语句/条件 | 节点编号 | 程序语句/条件 |
| --- | --- | --- | --- |
| 1 | 计算 target、配置、risk 与包黑名单标志 | 9 | 返回 `ConfirmRequired`（LOW 只读确认） |
| 2 | `policy.isTargetForbidden(target, checkPackageBlacklist)` | 10 | 生成 `snapshotId` 并保存 `PENDING` 快照 |
| 3 | 返回 `HardBlock`（`ERR_SAFETY_BLOCKED_BLACKLIST`） | 11 | `!forceConfirmation && (context.fullAutoAuthorize \|\| provider() \|\| config.fullAutoAuthorize)` |
| 4 | `isSensitiveUiDetected \|\| (tool=="ui_input" && target=="password")` | 12 | 返回 `AllowWithSnapshot`（完全授权分支） |
| 5 | 返回 `SensitiveHandoff`（`ERR_SAFETY_SENSITIVE_UI`） | 13 | `!forceConfirmation && allowSessionWaivers && risk==MEDIUM && isForeground && domainKey∈waivers` |
| 6 | `risk == RiskLevel.LOW` | 14 | 返回 `AllowWithSnapshot`（会话豁免分支） |
| 7 | `context.autoAllowReadOnly && configuration.autoAllowReadOnly` | 15 | 构造预览详情并返回 `ConfirmRequired`（含 `snapshotId`） |
| 8 | 返回 `AutoAllow` | 16 | 函数结束（所有返回汇聚） |

## 11.3 环形复杂度、独立路径与条件组合覆盖

**流图环形复杂度**：节点数 $N=16$，边数 $E=21$，判定节点数 $P=6$（节点 2、4、6、7、11、13，复合布尔表达式在控制流层作为一个分支谓词节点，其子条件在下面做条件组合覆盖）。计算公式：

$$V(G) = E - N + 2 = 21 - 16 + 2 = 7 = P + 1$$

因此基本路径测试要求覆盖 7 条线性无关的独立路径。

| 路径 | 节点序列 | 业务含义 |
| --- | --- | --- |
| Path 1 | `1→2→3→16` | 命中受限路径/黑名单包，硬拦截 |
| Path 2 | `1→2→4→5→16` | 未命中黑名单，但检测到敏感界面，交还人工 |
| Path 3 | `1→2→4→6→7→8→16` | LOW 只读风险且双端只读自动放行开启，直接执行 |
| Path 4 | `1→2→4→6→7→9→16` | LOW 风险但至少一处只读自动放行关闭，请求确认 |
| Path 5 | `1→2→4→6→10→11→12→16` | 非 LOW 风险先落快照，非强制确认且完全授权开启，带快照放行 |
| Path 6 | `1→2→4→6→10→11→13→14→16` | 不满足完全授权，但满足 MEDIUM 会话豁免条件，带快照放行 |
| Path 7 | `1→2→4→6→10→11→13→15→16` | 不满足任何自动放行豁免，携带快照请求人工确认 |

**条件组合覆盖**：对两个关键复合谓词展开子条件真值组合。`T` 表示真、`F` 表示假、`-` 表示在该组合下与结果无关（短路或不影响后续分支判定）。

| 目标判定 | 组合编号 | 子条件 1 | 子条件 2 / 其余条件 | 判定结果 | 对应测试场景 |
| --- | --- | --- | --- | --- | --- |
| 节点 7：`A=context.autoAllowReadOnly && B=config.autoAllowReadOnly` | C7-1 | A=T | B=T | T → 节点 8 | `WB-SG-03` |
| 同上 | C7-2 | A=T | B=F | F → 节点 9 | 配置关闭只读自动放行 |
| 同上 | C7-3 | A=F | B=T | F → 节点 9 | 会话上下文关闭只读自动放行 |
| 同上 | C7-4 | A=F | B=F | F → 节点 9 | 双开关均关闭（边界） |
| 节点 13：S = `!force && allowWaivers && risk==MEDIUM && foreground && domainKey∈waivers` | C13-1 | 全部成立（T,T,T,T,T） | — | T → 节点 14 | 前台 MEDIUM 已豁免目标 |
| 同上 | C13-2 | risk=T，其余必要项=T，仅 `force` 为真（`!force=F`） | 其余成立 | F → 节点 15 | 高危强制确认不可被豁免（`WB-SG-06` 对应边界） |
| 同上 | C13-3 | risk=HIGH（非 MEDIUM），其余成立 | `allowWaivers=T` | F → 节点 15 | 高危不豁免，即便勾选同域豁免 |
| 同上 | C13-4 | `foreground=F`（后台会话），其余成立 | — | F → 节点 15 | 后台请求返回后台审批路由信息 |

独立路径的测试实例（汇总 7 条；每条均同时核对返回类型/错误码与副作用计数，而非只看文字提示）：

| 用例名称与目的 | 覆盖路径 | 预置条件与输入步骤 | 期望结果 | 实际结果与自动化依据 |
| --- | --- | --- | --- | --- |
| WB-SG-01：黑名单硬拦截 | Path 1 | 构造 `file_list`，路径 `/data/data/com.tencent.mm`；调用 `evaluate` | 返回 `HardBlock`，`ERR_SAFETY_BLOCKED_BLACKLIST`，不生成可执行写入 | 通过；`SafetyGateContractTest` / `BlacklistPolicy` 等价类测试 |
| WB-SG-02：敏感界面交还 | Path 2 | `ui_input` 且目标为 `password` 或 `isSensitiveUiDetected=true` | 返回 `SensitiveHandoff`（`ERR_SAFETY_SENSITIVE_UI`），不进入快照写入和命令执行 | 通过；`sensitiveScreenDetectedByGatewayNeverReceivesInputEvenWithFullAuthorization` |
| WB-SG-03：只读自动放行 | Path 3 | `file_list`（LOW），`context.autoAllowReadOnly=true` 且配置允许 | 返回 `AutoAllow` | 通过；只读门控契约测试 |
| WB-SG-04：只读关闭自动放行转确认 | Path 4 | `file_list`（LOW），`context.autoAllowReadOnly=false` | 返回 `ConfirmRequired`（`riskLevel=LOW`，含新 `approvalId`） | 通过；审批契约测试 |
| WB-SG-05：完全授权带快照放行 | Path 5 | MEDIUM `app_op_set`，`forceConfirmation=false`，`fullAutoAuthorize=true` | 先保存 `PENDING` 快照，返回 `AllowWithSnapshot(snapshotId)` | 通过；`appOpChangeStoresOriginalStateApprovalAndVerifiedRollback` |
| WB-SG-06：MEDIUM 会话豁免与 HIGH 强制确认 | Path 6 / Path 7 | 分别注入 `sessionDomainWaivers` 命中与 `forceConfirmation=true` | 前者返回 `AllowWithSnapshot`（Path 6）；后者即便有豁免也返回 `ConfirmRequired`（Path 7） | 通过；`SafetyIntegrationTest` 与 `SafetyGateContractTest` |

## 11.4 黑盒测试：功能、等价类划分与测试用例

**测试功能**：不查看内部代码，从外部输入与可观察结果验证三类边界——文件路径与目标规范化、`@` 实体引用与工具参数契约、受限 Shell 命令长度/语法/超时与审批外显行为。

| 输入因素 | 有效等价类编号与定义 | 无效等价类编号与定义 |
| --- | --- | --- |
| 文件/目录路径 | `VE1`：`/sdcard/` 或 `/storage/emulated/0/` 下已存在的普通测试路径；`VE2`：规范化后合法且指向公开下载目录的绝对路径 | `IE1`：包含 `..` 路径穿越；`IE2`：`/data/data`、`/system` 等受限前缀；`IE3`：通过符号链接/别名解析后落入受限目录；`IE4`：空路径或缺失参数 |
| 应用包名 | `VE3`：合法 Android 包名格式且非受保护核心包，如 `io.github.jiangyulin1.dsonandr` | `IE5`：空串、含空格或 Shell 元字符；`IE6`：受保护系统/金融包（`com.android.systemui` 等） |
| 受限 Shell 命令 | `VE4`：非空 UTF-8 字符串、字节长度 `1..2048`，属于白名单只读诊断命令且无未转义管道/重定向注入 | `IE7`：空串；`IE8`：UTF-8 字节数 > 2048；`IE9`：包含未允许执行符或危险语法；`IE10`：缺少 `command` 字段 |
| 命令超时 `timeout_ms` | `VE5`：`100 ≤ timeout ≤ 60000` ms 整数（越界钳制亦需显式记录） | `IE11`：非数值类型或负数（参数类型/范围拒绝或钳制策略核对） |

有效等价类测试用例（每个用例至少覆盖一个有效等价类）：

| 用例编号与名称 | 覆盖等价类 | 测试步骤（输入） | 期望与实际结果 | 测试来源 |
| --- | --- | --- | --- | --- |
| BB-01 合法路径列目录 | VE1 | 调用 `file_list(path="/sdcard/Download")` 并返回只读结果 | 期望返回目录项且无写入；实际通过 | `BlackboxContractTest` / 真机视频存储段 |
| BB-02 `@` 应用与路径注入上下文 | VE1、VE3 | 输入携带 `com.demo.app` 与 `/sdcard/Download` 引用的提示词 | 上下文包含对应包名与目录引用；实际通过 | `context assembler injects @app and @path mentions into user prompt` |
| BB-03 默认工具目录完整性 | VE4 | 读取 `ToolRegistry` 默认注册表 | 期望恰好 19 个业务工具；实际通过 | `default tool registry exposes 19 structured domain tools` |
| BB-04 受限命令 2048 字节有效边界 | VE4 | 构造合法只读命令并贴近 2048 字节上限 | 边界内通过策略检查；实际通过 | `shizuku_raw_shell enforces 2048 utf8 byte boundary...` |
| BB-05 可点击普通控件免额外确认 | VE3 | 控件树中目标为普通按钮且无危险文案 | 不触发高危确认要求；实际通过 | `ordinaryClickableNodeDoesNotRequestApproval` |

无效等价类测试用例（每条用例只突出一个主要无效因素，避免多错误互相掩盖）：

| 用例编号与名称 | 覆盖等价类 | 测试步骤（输入） | 期望结果 | 实际结果与测试来源 |
| --- | --- | --- | --- | --- |
| BB-06 路径 `..` 穿越 | IE1 | 传入 `/sdcard/Download/../../data/data/x` | 路径遍历黑名单拦截，返回保护错误 | 通过；`blacklist policy enforces path traversal...` |
| BB-07 受限系统分区路径 | IE2 | 对 `/data/data/com.tencent.mm` 或 `/system/...` 发起读写 | `HARD_BLOCK` / `ERR_SAFETY_BLOCKED_BLACKLIST`，通道写入为 0 | 通过；`SafetyGateContractTest` / `ToolBoundaryTest` |
| BB-08 别名解析进入私有目录 | IE3 | 传入指向私有目录的符号链接/别名路径 | 经 `resolvePathJson` 规范化后仍判受保护，执行前拒绝 | 通过；`filesystemAliasIntoProtectedPathIsRejectedBeforeExecution` |
| BB-09 受保护包启动/操作 | IE5、IE6 | 对 `com.android.systemui` 执行非只读受限操作 | 硬拦截且不拉起目标 | 通过；`ui_launch_app targeting protected package is hard blocked` |
| BB-10 超长命令 >2048 字节 | IE8 | 构造 2049 字节命令传入 `shizuku_raw_shell` | 返回参数/长度边界失败，不执行命令 | 通过；`shizuku_raw_shell enforces 2048 utf8 byte boundary...` |
| BB-11 复杂不可审查命令语法 | IE9 | 命令含策略禁止的重定向/执行包装语法 | 返回 `ERR_RAW_COMMAND_POLICY` 或拒绝执行 | 通过；`rawCommandGrammarRejectsUninspectableExecution...` |
| BB-12 破坏性按钮自动模式下仍确认 | IE6 扩展 | 在完全授权模式下让 `ui_tap` 命中删除/支付类按钮 | 强制弹确认卡，不自动注入点击 | 通过；`destructiveButtonRequiresConfirmationEvenInAutomaticMode` |

## 11.5 智能体决策正确性与 79 项自动化回归结果

智能体决策验证采用“脚本模型给定工具调用序列 + 真实网关/安全门控 + 记录型模拟通道”的方法：测试检查的是实际调用了哪些工具、目标参数是什么、调用了几次、是否产生被禁止的写入、会话是否到达终态，而不是搜索回复里有没有“成功”二字。`CoordinatorAgentTest` 覆盖两类子任务并行委派与汇总，并新增第 4 个用例锁定空白草稿会话最多一个、删除会话不会因兜底逻辑新建空会话的缺陷（对应 `v1.1.2`）。

终版 `v1.1.2` 对应 GitHub Actions 运行 `51341542272`（提交 `45fb86c`）。我们从该运行下载 `core-test-reports` 和 `room-schemas-and-tests` 两份产物，逐个解析其中 20 份 `TEST-*.xml` 原始文件并用统计脚本求和：核心模块 13 个测试类共 53 项，宿主模块 7 个测试类共 26 项，合计 79 项通过，失败 0、错误 0、跳过 0。该结果相比旧稿的 78 项，差异正是 `CoordinatorAgentTest` 从 3 项增至 4 项。

**表 11-2 v1.1.2 CI 51341542272 JUnit XML 逐类统计**
| 模块 | 测试类 | 用例数 | 失败 | 错误 | 跳过 |
| --- | --- | --- | --- | --- | --- |
| 核心 | `ApprovalQueueTest` | 2 | 0 | 0 | 0 |
| 核心 | `ArbitratorConcurrencyTest` | 3 | 0 | 0 | 0 |
| 核心 | `BlackboxContractTest` | 5 | 0 | 0 | 0 |
| 核心 | `ContextAssemblerTest` | 3 | 0 | 0 | 0 |
| 核心 | `CoordinatorAgentTest` | 4 | 0 | 0 | 0 |
| 核心 | `DecisionCacheTest` | 3 | 0 | 0 | 0 |
| 核心 | `FilePreviewAndRecoveryTest` | 5 | 0 | 0 | 0 |
| 核心 | `ModelEndpointTest` | 3 | 0 | 0 | 0 |
| 核心 | `ProductionCacheTest` | 3 | 0 | 0 | 0 |
| 核心 | `PromptInjectionTest` | 3 | 0 | 0 | 0 |
| 核心 | `SafetyGateContractTest` | 2 | 0 | 0 | 0 |
| 核心 | `SafetyIntegrationTest` | 11 | 0 | 0 | 0 |
| 核心 | `ToolBoundaryTest` | 6 | 0 | 0 | 0 |
| 宿主 | `ApprovalNotificationTest` | 1 | 0 | 0 | 0 |
| 宿主 | `CredentialAndProfileTest` | 6 | 0 | 0 | 0 |
| 宿主 | `PathInspectorTest` | 2 | 0 | 0 | 0 |
| 宿主 | `PersistenceDatabaseTest` | 7 | 0 | 0 | 0 |
| 宿主 | `PolicySkillsAndAuditTest` | 4 | 0 | 0 | 0 |
| 宿主 | `SessionPersistenceTest` | 3 | 0 | 0 | 0 |
| 宿主 | `UiTreeParserTest` | 3 | 0 | 0 | 0 |
| **合计** | **20 个测试类** | **79** | **0** | **0** | **0** |

## 11.6 真机验收、缺陷闭环与性能边界

| 验收链路 | 设备与版本条件 | 实测观察（来自终版视频与仓库记录） | 结果与边界 |
| --- | --- | --- | --- |
| 模型与 Shizuku 基座 | Xiaomi 15，Android 16 / HyperOS 3.0，Shizuku UID 2000 | 配置页模型服务与 Shizuku 守护就绪；守护身份探针确认 UID 2000 运行上下文，密钥加密存储 | 通过；验证环境依赖已启动的 Shizuku 与可达模型服务 |
| 7 步只读存储体检 | 下载目录与常用存储位置 | 自动连续调用只读工具完成 7 步扫描，界面折叠展示协助明细并输出中文汇总，未弹删除确认 | 通过；只读链路 |
| 配置 Diff 改写与撤销 | `/sdcard/Download/demo.conf` | 确认卡显示风险与倒计时，用户点“确认执行”后 `max_retries` 由 3 变为 5 并生成 `.bak`；在设置页点击撤销后恢复原值 | 通过；演示包含确认与撤销，不包含“暂不执行”点击分支（拒绝分支由自动化测试覆盖） |
| 跨应用计算器与悬浮条 | 系统计算器应用 | 发现残留算式后进入暂停纠偏，随后完成 `7+8=15`，顶部悬浮条变绿并自动收起 | 通过；特定系统计算器界面下验收 |

真机联调推动的真实优化包括：早期桌面 JDK `java.net.http.HttpClient` 在 Android ART 中抛 `NoClassDefFoundError`，改为 `HttpURLConnection` 兼容实现（PR #19）；Android 16 Edge-to-Edge 增加 `statusBarsPadding/navigationBarsPadding/imePadding`；Activity 重建丢失内存流改为应用级 `ConsoleUiStateHolder`；中文输入改为剪贴板加粘贴按键；许修华修复守护进程大输出管道互等与并发急停遗漏（PR #20）。

性能数据的边界必须写清：477 ms（另一历史记录为 496 ms）冷启动和 130 ms 模型探针均为早期版本单机单次读数，不作为终版平均值。视频标注了分段加速，不能按视频墙钟时长推算真实任务耗时。自动化测试中的 79/79 通过率证明既定代码分支行为符合预期，不能外推为大模型对开放中文指令的普遍准确率。

# 第 12 章 软件部署与发布

本章说明一键安装部署方式、构建命令、首次运行检查、版本签名边界，并按敏捷“软件使用说明”模板给出最终用户操作指南。

## 12.1 部署架构与运行依赖

课程部署形态为**自包含 Android APK 安装包**（非 Docker）。APK 内部包含应用界面、多智能体协调器、19 项工具定义、4 份内置 `SKILL.md` 技能正文、Room 数据库与 Shizuku 客户端 SDK；不包含大模型权重，也不捆绑 Shizuku 服务端安装包。运行完整设备功能还需要两项外部条件：一台启动并授权本应用的 Shizuku 服务（普通手机可通过无线调试激活），以及一个网络可达的 OpenAI 兼容模型服务和有效凭据。因此“纯离线零外部依赖推理”不是本软件当前承诺。

## 12.2 一键构建、安装与启动命令

仓库根目录 `README.md` 已给出可直接复制的一键命令。开发者本地构建需安装 JDK 21 和 Android SDK 35（环境变量 `ANDROID_HOME`），项目自带 Gradle Wrapper：

```bash
# Windows PowerShell 等价写法：.\gradlew.bat ...
./gradlew :core:test
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.jiangyulin1.dsonandr/.ui.MainActivity
```

教师直接验收无需编译源码，安装本提交包 `04-可执行安装包/ds-on-andr-v1.1.2-debug.apk` 即可。也可通过 `adb install -r ds-on-andr-v1.1.2-debug.apk` 覆盖安装同包名同签名版本；若手机已有其他来源签名的同名包导致 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，先备份聊天记录再卸载旧包安装。

## 12.3 首次运行检查

| 步骤 | 操作 | 通过判据 |
| --- | --- | --- |
| 1 安装与权限 | 安装 APK 并启动，允许通知权限；按需允许悬浮窗权限（保活自举也会执行 `SYSTEM_ALERT_WINDOW allow`） | 首页正常显示，无启动崩溃 |
| 2 配置模型 | 在模型配置窗选择预设或输入 Base URL、模型名与 API Key，点击“测试连接” | 探针返回连通成功；保存后密钥不明文落 Room |
| 3 配置 Shizuku | 启动 Shizuku 服务 → 点击请求授权 → 执行通道自检与保活自举 | 状态变为 `READY`，身份探针显示 `uid=2000`（或 Sui UID 0） |
| 4 只读冒烟测试 | 输入“扫描下载目录，只看不删” | 生成只读工具轨迹与中文目录摘要，无确认卡阻断 |
| 5 安全写入冒烟测试 | 用专用测试文件 `/sdcard/Download/demo.conf` 修改一个数值，检查确认卡后批准，再到设置页撤销 | 确认前不改文件；批准后生成 `.bak`；撤销后恢复旧值 |

## 12.4 发布版本、安装包内部版本号与签名说明

项目里程碑版本按 `v0.9.0 → v1.0.0 → v1.0.2 → v1.1.0 → v1.1.1 → v1.1.2` 演进。最终封版标签为 **`v1.1.2`**（提交 `45fb86c`），修复了空白草稿会话可重复新建和删除按钮反向增生“新对话”的问题。

这里特别说明一个老师安装时可能看到的细节：随 Release 提供的 `ds-on-andr-v1.1.2-debug.apk` 由 CI 的 `assembleDebug` 任务直接构建，该任务未显式传入 `-PreleaseVersionName`，因此 **APK 内部 AndroidManifest 的 `versionName` 为 `1.0.3-dev`、`versionCode` 为 `10300`**（`app/build.gradle.kts` 的默认占位值）；而源码标签、代码内容和验收批次为 `v1.1.2`。仓库另有 `release.yml` 正式 Release 工作流，会通过 `-PreleaseVersionName` 和 `-PreleaseVersionCode` 把版本参数传入 Release 构建。

当前提交 APK 使用 Android Debug 签名以便课堂直接安装，未使用团队长期持有的正式商业证书。CI 中的发行签名自检使用一次性临时证书，验证的是“给定正确证书能签、换错误证书能被拒绝”的流水线逻辑，临时产物不作为正式签名包发布。Debug 包 `isMinifyEnabled` 与 `debuggable` 配置面向联调；若用于正式分发，应配置正式证书并运行签名校验脚本。

## 12.5 软件使用说明（按使用手册模板展开）

**1. 文档简介**——目的：让首次使用者能独立完成安装、配置、巡检、改写撤销和跨应用接管。范围：面向普通手机用户、测试人员和维护开发者，覆盖 Android 10（API 29）及以上设备，终版验收设备为 Android 16。常用缩略语：APK（Android 安装包）、Shizuku（通过 ADB/无线调试激活的特权桥）、UID 2000（shell 用户标识）、AIDL（Android 接口定义语言，用于 Binder IPC）、AppOps（Android 细粒度应用操作权限）、Skill（可插拔的 `SKILL.md` 运维规范）。参考资料：项目 `README.md`、`docs/09-软件使用手册.md` 及本报告第 11～12 章。

**2. 软件简介与初始“登录”（配置）**：本软件没有传统账号密码登录，进入应用的“登录/准入”条件是模型接口可用与 Shizuku 通道授权。普通用户可只用对话与只读巡检；执行写入前建议保持“完全授权”关闭。配置步骤：进入设置/配置窗口 → 填写模型地址、模型名、API Key 并测试连接 → 启动 Shizuku 并授权 → 执行自检与保活自举。

| 功能入口与适用用户 | 操作步骤 | 正常反馈 | 异常与处理方法 |
| --- | --- | --- | --- |
| 日常对话（所有用户） | 在底部输入框输入问题并点发送；运行中可点右侧停止 | 流式显示回复并保存到左侧会话列表 | 超时或 401：检查模型地址、Key 与网络；不要反复连点发送 |
| 引用与技能（所有用户） | 点 `+` 选“引用应用/选择文件”或输入 `@`；选“快捷技能”或输入 `/存储清理` | 输入框上方出现实体 Chip 或加载对应技能说明 | 找不到目录：先确认 Shizuku 已就绪并检查路径权限 |
| 存储巡检（用户） | 点击欢迎页存储卡，或输入“检查下载目录占用，不要删除” | 显示只读工具折叠明细和空间分布建议 | 私有目录不可读：应用只读取系统允许范围，改用公开下载目录 |
| 配置改写与撤销（用户） | 指定测试文件与期望值 → 阅读确认卡 Diff → 点“确认执行” → 需要恢复时进入设置页审计记录点撤销 | 生成 `.bak` 并更新目标值；撤销后恢复原值 | 若文件已被外部修改，提示 `ERR_TARGET_CHANGED` 并停止；重新读取后再申请 |
| 权限审计与回滚（进阶用户） | 输入“检查某应用剪贴板/后台权限” → 确认修改建议 → 在审计卡回滚 | 保存原权限状态并在回滚后恢复 | 系统限制某些受保护包修改：按安全提示放弃，不强绕系统限制 |
| 跨应用自动化与接管（用户） | 下达“打开计算器计算 7+8”等指令，切出聊天页观察顶部悬浮条 | 悬浮条显示进度；可暂停纠偏，完成后变绿自动收起 | 命中密码/验证码框会自动停止输入并交还人工；红色停止会终止全部运行会话（慎用） |
| 历史、设置与退出（所有用户） | 左抽屉切换/删除会话；设置页查看审计与修改安全策略；系统返回键或划掉任务卡片退出界面 | 重启应用后历史可恢复，旧审批不会自动重放 | 删除会话会级联清理消息和审批，但审计快照按设计保留；全局急停会影响并行会话 |

# 第 13 章 项目总结与经验分享

## 13.1 关键工程决策带来的经验

项目最重要的一次认知转变是：大模型擅长理解意图和拆解步骤，但模型输出的自然语言和工具 JSON 都只是“提案”。把确定性安全规则、数据库快照、版本核对和幂等审批从模型手里拿出来交给代码对象后，系统才真正具备可验证性。三次代表性改进——审批期间文件变化检测（拒绝时写入次数为 0）、审批与审计分离（同意但结果未知仍保留快照）、会话隔离与资源锁（并行不抢屏、不串单）——都来自先写失败场景测试再改实现的路径。

## 13.2 个人与团队协作反思

许修华在审查他人 Shizuku 骨架时发现并修复了管道阻塞与并发急停缺陷，这一过程说明“代码能编译”与“边界条件安全”之间隔着真实进程模型：管道容量、守护线程生命周期、集合并发覆盖和取消时序都需要结合 OS 原理分析。团队协作方面，早期 PR 曾出现合并后补审或合并时未解决修改请求的情况，后续通过自动化审查规则明确“CI 全绿 + 人工 Approve + 不自审自合”，并在 PR 中同步核验 `dev` 冲突。

# 第 14 章 课程回顾与拓展学习

## 14.1 用一条核心需求贯通五个生命周期阶段

课程要求完整体验“需求 →（需求及设计）建模 → 编码 → 测试 → 部署 → 迭代”。下表以“安全改写并恢复配置文件”这一条高优先级需求为主线，汇总各阶段输入、方法、产物和度量指标，作为全篇结构的浓缩索引。

| 生命周期阶段 | 细化展开方式（对应模板） | 本项目具体产物与证据 | 阶段出口判据 |
| --- | --- | --- | --- |
| 1. 需求分析（第 4 章） | 用户故事基本信息表（ID/优先级/迭代/处理人/分类）+ 三段式故事 + 正常与异常编号验收条件 + 非功能约束 | US-009 / US-010 / R3：修改 `demo.conf` 必须先看真实 Diff、拒绝或超时保持原值、外部改动时禁止覆盖；`docs/01` | 每条验收条件可观察、可测试，黑名单边界明确 |
| 2. 需求及设计建模（第 5～8、16 章） | UML 用例图/类图/顺序图/状态机要素表；数据库概念→逻辑→物理模型与逐表字段约束；接口请求/响应参数表与示例；界面分区元素表 | 图 5-1～5-5、图 6-1、图 7-1、图 8-1～8-3；8 表 58 字段；14 个 AIDL、19 项工具；`.mdj` 源工程 | 用例、类、消息、数据表、接口字段与工具名一一对应，模型保存为 `.mdj` |
| 3. 编码（第 1～2、7、9～10 章） | 按核心类职责与执行时序分层实现；接口注入隔离真机与模拟通道；并发锁与幂等条件更新保证一致性 | `:core`（网关、SafetyGate、AgentCore）+ `:app`（ShizukuUserService、Room 仓储、Compose 界面）；19 项业务工具 + 2 项编排工具 | 核心模块不依赖 Android SDK；代码片段与类图/顺序图接口一致 |
| 4. 测试（第 11 章） | 白盒：程序流程图、流图、`V(G)`、独立路径、条件组合覆盖、路径实例卡；黑盒：有效/无效等价类及用例；智能体决策断言调用与副作用 | `SafetyGate` `V(G)=7`、7 条独立路径；有效 5 组/无效 7 组黑盒用例；20 个测试类 79 项 JUnit 全绿；Xiaomi 15 四链路视频 | 不仅断言提示文案，还断言写入次数、错误码、快照状态与数据库重开结果 |
| 5. 部署（第 12 章） | 部署依赖说明、一键构建/安装/启动命令、首次运行五步检查、版本与签名边界、按角色/功能的软件使用手册 | `ds-on-andr-v1.1.2-debug.apk`（29.75 MB）、GitHub Release 与 CI `51341542272`、第 12.5 节操作表 | 干净手机可安装启动；按五步检查完成模型、Shizuku、只读与写入冒烟验收 |
| 6. 迭代（第 3、11～14 章） | 真机反馈 → 定位根因 → 提交 PR 与回归测试 → 新版本标签 | PR #19 网络兼容、PR #20 管道与急停、PR #31/32 安全与迁移、PR #40/#41 界面与报告、`v1.1.1→v1.1.2` 空会话缺陷修复 | 每个缺陷修复都留下回归用例、PR 记录和 CI 证据 |

## 14.2 课程知识拓展与后续实验设计

后续拓展重点有两个方向。其一是把“程序执行正确率”与“模型决策准确率”分开测量：建立独立的中文指令评测集，覆盖同义改写、缺少目标、多目标歧义和恶意注入提示四类，每条标注允许工具、必需参数和禁止动作，固定模型版本、温度和缓存状态后多次重复，统计工具选择准确率、误放行次数、澄清追问率与端到端时延分位数。其二是完善非目标边界的平台兼容测试：例如不同 Android 厂商的剪贴板限制、无线调试断开后 Shizuku 自恢复、以及正式发行证书下的 Release 包全流程验收。上述属于已明确的后续实验方案，不冒充已完成测试数据。

# 第 15 章 参考文献

[1] 《软件工程》课程组. 2026-2027-1《软件工程》课程大作业纲要（2026 试行版）[Z]. 2026.（16 章结构、技术底线、评分权重与六项交付清单依据）

[2] ds-on-andr 项目组. ds-on-andr 源码与全生命周期文档仓库[EB/OL]. https://github.com/jiangyulin1/se-group-project ，默认分支 main，终版代码标签 v1.1.2（commit 45fb86c）。

[3] ds-on-andr 项目组. 需求分析与用户故事、产品功能与界面设计（docs/01、docs/02）[Z]. 2026.

[4] ds-on-andr 项目组. 系统架构与 UML 建模、StarUML 工程 ds-on-andr.mdj 及导出图集（docs/03、deliverables/uml/）[Z]. 2026.

[5] ds-on-andr 项目组. 数据库设计、Room Schema 3.json 与 PersistenceEntities.kt（docs/04、app/schemas/）[Z]. 2026.

[6] ds-on-andr 项目组. 接口与工具协议设计、IPrivilegedDaemon.aidl、BuiltinToolCatalog.kt（docs/05）[Z]. 2026.

[7] ds-on-andr 项目组. 测试计划与白盒黑盒用例及终版 JUnit XML（docs/07、GitHub Actions Run 51341542272：core-test-reports 与 room-schemas-and-tests）[EB/OL]. https://github.com/jiangyulin1/se-group-project/actions/runs/51341542272

[8] ds-on-andr 项目组. 敏捷开发记录与团队分工、软件使用手册（docs/08、docs/09）及团队贡献量百分比表.xlsx [Z]. 2026.

[9] ds-on-andr 项目组. Release v1.1.2 发布说明、安装包与 Xiaomi 15 演示视频[EB/OL]. https://github.com/jiangyulin1/se-group-project/releases/tag/v1.1.2

[10] Google. Android Developers Documentation: Shizuku UserService（第三方库文档 https://shizuku.rikka.app/）、Room Persistence Library、Jetpack Compose[EB/OL]. 2026.

# 第 16 章 智能体设计专章

## 16.1 智能体类型与目标

本系统属于“大语言模型 + 确定性规则门控 + 多智能体协作”的混合智能体：语言模型负责自然语言理解、任务拆解与工具参数生成；确定性代码负责权限、安全、快照、资源互斥与结果核验。主控协调智能体（`CoordinatorAgent`）面向用户维护主对话目标；5 类专业子智能体分别为存储分析（`storage_inspector`）、权限审计（`permission_auditor`）、日志诊断（`debug_diagnoser`）、界面自动化（`ui_automator`）和包部署改写（`package_ops`）。满足课程大模型与多智能体两类及格线：自然语言生成结构化工具调用并带缓存；主控与多个领域 Agent 协作。

## 16.2 环境—感知—决策—执行循环

| 环节 | 输入/动作 | 代码与约束 |
| --- | --- | --- |
| 环境 | Android 设备文件系统、应用与权限状态、前台窗口、Shizuku 可用性、模型服务网络状态 | 设备只读观测与系统真实状态为准 |
| 感知 | 读取用户文本、`@` 引用、`/` 技能、设备前提上下文、历史消息与上轮工具回执 | `ContextAssembler` 组装四层上下文，裁剪超长输出 |
| 决策 | 直接回答、加载技能、委派子智能体或调用业务工具 | 模型输出 `tool_calls`，但目标与风险由 `SafetyGate` 复核 |
| 执行 | 网关检查资源锁、敏感页、审批、版本与屏幕指纹后调用 `PrivilegedChannel` | 任何检查失败提前返回 `ToolResult(false, errorCode, ...)` |
| 反馈 | 工具结果转为 `role="tool"` 消息回填对话，主控决定继续调用或总结输出 | 主控默认最多 12 轮、子智能体最多 6 轮；非低危结果禁止复用旧计划缓存 |

## 16.3 知识表示与数据结构

知识以四种结构化形式存在：一是领域值对象与消息协议（`ToolInvocation` 表示一次调用上下文，`GateDecision` 表示门控裁决，`ToolResult` 表示执行回执）；二是工具 JSON Schema（19 项工具的参数名、类型和必填约束直接随 `tools` 发给模型，减少模型瞎猜字段名）；三是 Skill 知识包（内置 4 份 `SKILL.md` 规范，分别对应存储、权限、日志和部署等领域步骤，只在命中任务时把正文加入上下文，其余仅保留名称和触发摘要）；四是持久化记忆（Room 中的消息、技能、审批、快照与 `tool_decision_cache`）。默认上下文窗口为 12 轮，工具输出提供约 4,000 字符的裁剪预算并保留首尾关键信息。

## 16.4 算法/模型选型与训练流程

模型接口兼容 OpenAI Chat Completions，课堂配置与验收使用 DeepSeek 官方兼容端点（如 `deepseek-flash`），也可切换其他支持 Function Calling 的兼容模型或本地 Ollama。选型原因不是自研权重，而是需要稳定的结构化工具调用与流式增量解析。项目**没有自行训练权重，也没有执行微调**；模型能力提升主要依靠领域提示约束、按需加载的 Skill 操作规范、少样本上下文与确定性执行反馈。决策缓存采用“意图/上下文签名 → 只读计划摘要 + 命中次数 + 过期时间”的键值结构，成功只读计划参考保留约 60 秒，白名单只读观测短期复用最多约 5 秒；任何写操作递增缓存代际使旧计划失效。

## 16.5 与 OO 系统的接口设计及顺序说明

![图 16-1 父子智能体并行协作顺序](figures/seq.png)

图 16-1 复合巡检中的主控与两个子智能体协作顺序（按 `AgentCore.kt` 整理）

主控与 OO 系统通过两个边界连接：向上通过 `LlmClient` 与外部模型通信（不直接持有 Android 上下文），向下通过 `ToolExecutionGateway` 调用 `PrivilegedChannel`（不知道底层是 Binder 还是 Mock）。`delegate_subagents` 的参数是 `{tasks: [{role, goal}, ...]}` 数组；`handleDelegateSubAgents` 用 `coroutineScope + async` 并发启动各子智能体，子智能体共享同一个 `ToolExecutionGateway` 和资源仲裁器，因此两个子任务即使同时想操作屏幕，也会被 `UI_SCREEN` 锁串行化。`awaitAll` 返回各分支角色、成功标记、耗时与摘要后，主控再组织自然语言答复。

## 16.6 性能评估

| 评估问题 | 现有证据与数值 | 可得结论与不可外推范围 |
| --- | --- | --- |
| 多智能体编排路径是否闭环 | `CoordinatorAgentTest` 4 项通过（含并行委派工具参数核对和终态断言） | 确定性脚本场景下编排与汇总链路可运行；未测量真实模型自由拆解的普遍准确率 |
| 安全冲突与并发仲裁是否有效 | `SafetyIntegrationTest` 11 项、`ArbitratorConcurrencyTest` 3 项、`FilePreviewAndRecoveryTest` 5 项全部通过 | 版本冲突写入次数为 0、屏幕操作互斥等机制在测试条件下成立 |
| 缓存机制是否存在且能失效 | `DecisionCacheTest`（3 项）与 `ProductionCacheTest`（3 项）通过 | 覆盖命中、失效与上下文变化；未量化节省 API 费用的百分比 |
| 端侧冷启动与响应速度 | 历史 v1.0.2 单机记录冷启动 477 ms（另记 496 ms）、模型探针 130 ms；终版视频为分段加速录屏 | 只能作为早期版本量级参考；不能当作 v1.1.2 的平均时延或 P95 指标 |

综合而言，第 11 章的 79 项测试通过率（79/79）衡量的是程序在既定场景下的行为正确性；模型本身在自然分布指令上的准确率需要第 14.2 节所述独立评测集补充测量。

## 16.7 伦理与风险

**隐私风险**：文件目录名、应用列表、`logcat` 和控件树可能包含个人聊天、账号或位置信息。使用远程模型 API 时，进入上下文的这些内容会离开手机；演示时应使用专用测试目录和测试账号，不读取私人通知，API Key 只保存在 Keystore 加密的凭据存储中。**误操作与财产风险**：删除文件、安装 APK、修改系统权限和模拟点击都不可逆或部分不可逆，因此默认关闭完全授权，危险命令与破坏性按钮强制逐次确认，受保护金融与系统核心包列入黑名单。**自主权与责任边界**：模型可以生成看似合理的解释，但只有设备回读和审计记录才能证明结果；当结果无法核实时系统标注 `UNKNOWN` 而不是伪造成功，遇到密码、验证码和支付界面主动交还人工。最终决策责任由知情操作的用户和部署者承担，软件通过可查看的工具轨迹与快照保留追溯依据。
