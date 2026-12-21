# Room、SafetyGate 与 CI 需求实现核对

> 本文保留修复前的核对基线和遗漏记录；PR #32 的实现、验证结果及仍需验收的边界请看 [修复跟踪](requirements-remediation.md)。

## 核对范围和基线

本轮任务是核对需求与实现、找出遗漏；真机测试另行安排。本记录不代表这些遗漏已经修复，也不代表全项目验收通过。

- 本地实现基线：`fix/safety-audit-integration@6afe940f18127761fd5d46d5444b34b417aa4ac8`，包含 PR #29、#30、#31 的修改。
- 集成分支基线：`dev@8f8e8f0abd47451870d47329c62b4e675bda44b8`。本轮通过 GitHub API 核实 PR #31 仍为 open、未合并，head/base 分别与上述提交一致。
- 分工依据：[Issue #5](https://github.com/jiangyulin1/se-group-project/issues/5) 要求 Room 建模、SafetyGate 与配置管理规划，正文明确交付数据库设计文档；[团队分工](../08-敏捷开发记录与团队分工.md) 进一步列出七表、DAO、密钥存储、资源仲裁、缓存、CI 与发行签名配置。
- 需求依据：[需求与用户故事](../01-需求分析与用户故事.md)、[产品设计](../02-产品功能与界面设计.md)、[接口协议](../05-接口与工具协议设计.md)、[智能体专章](../06-智能体设计专章.md)、[测试计划](../07-测试计划与白盒黑盒用例.md)、[使用手册](../09-软件使用手册.md)。

核对方式为静态调用链检查、既有测试源码及 JUnit XML 复核、导出 schema 的 SQLite 约束实验。没有重新运行 Gradle，没有连接手机，没有修改运行代码，也没有执行真实权限变更、删除或安装命令。其他成员负责的界面、运行时和底层通道仅检查与本模块有关的接口，不据此宣布整个用户故事完成。

本文“已有实现”仅说明代码存在；“有自动测试”还要求找到对应测试。“待真机”不等于通过。“建议牵头”用于安排后续协作，不是对历史贡献的认定。

## 需求逐项对应

| 需求 / 验收点 | 当前证据 | 结论 |
| --- | --- | --- |
| Issue #5：E-R 图、逻辑模型、六张核心物理表 | `04-数据库设计.md`、`PersistenceEntities.kt`；七表包含原六表和新增模型配置表 | 文档和物理结构已对齐，尚待 PR 评审合入 |
| 数据库版本演进不得清空已有数据 | `DatabaseMigrations.FROM_1_TO_2`、builder 注册；旧六表数据升级测试 | 有实现和自动测试 |
| 会话与消息、审批的关联 | 实际外键及 CASCADE；删除会话后审计独立保留的测试 | 有实现和自动测试；审计不设外键是当前明确设计 |
| US-002.1：API Key 加密和脱敏 | `EncryptedKeyStore`、设置页掩码输入 | 正常分支有实现；失败回退违反加密要求，见 F06 |
| US-002.2：多套模型方案保存与切换 | `model_profiles` 及 DAO；UI 复制当前方案改预设 | 表和 DAO 存在，用户操作没有形成独立多方案管理，见 F07、F13 |
| US-002.3：模型连通性、首字节延迟、工具支持 | `LlmClient.probeConnection` 和设置页 | 跨模块缺口：只统计整次请求耗时，成功响应直接设置 supportsToolCalling=true；非本轮修复项 |
| US-003.4：屏幕互斥、同包写入互斥 | `DeviceResourceArbitrator` 和 `ArbitratorConcurrencyTest` | 锁的基本行为有自动测试；不等于多审批与急停端到端均正确 |
| US-004：实体与技能信息随历史保留（结合持久化要求） | `UiMessageItem` 有元数据，`persistMessage` 未写对应 JSON 列 | 缺失，见 F08 |
| US-005.2：只读请求自动放行 | `DefaultSafetyGate` LOW 分支和门控测试 | 默认分支有实现；只读工具参数安全另见 F03 |
| US-005.3：删除前确认路径和总字节数 | `file_delete`、门控预览、确认卡 | 有确认，无实际待删规模采集，见 F10 |
| US-005.4：核心路径与包硬拦截 | 路径词法规范化、前缀边界与包名测试 | 直接结构化目标有覆盖；原始命令和拼接参数边界不足，见 F03 |
| US-006.1–2：权限读取和变更接口 | `app_perm_inspect`、三个权限/启用状态工具 | 接口存在；解析完整性及手机命令兼容性由底层联调和后续真机确认 |
| US-006.3：变更前采集原值写入 Room | `MutationAudit.prepare` → gate 保存 → 工具执行；Room 适配器 | 有状态采集与仓储测试，但尚无真实 Shizuku + Room 的端到端验证 |
| US-006.4：恢复原值并记录回滚 | `AuditRecoveryService`、设置页撤销；权限恢复与失败校验测试 | 主流程有实现；旧记录可访问性不足，见 F11；冲突与中断语义见后续设计风险 |
| US-007.3：超长工具输出裁剪 | `ContextAssembler.truncateToolOutput`、上下文测试 | 有字符长度截断；不是完整 token 预算证明，本需求整体由智能体/测试成员联验 |
| US-008.1：UI 操作经过同一锁 | 目录工具标注 UI_SCREEN，网关包住读屏与注入 | 基本互斥有自动测试；实际输入兼容性待真机 |
| US-008.2：密码字段遮罩 | `parseUiXml`、`ui_read_screen`，Mock 脱敏测试 | 显式 isPassword 有实现；关键词输入框的文本仍可能保留，见 F02 |
| US-008.3：敏感屏幕交还人工 | 网关真实读屏后传敏感标记，敏感/失败/受保护包测试 | 标记传递已修复；解析失败和危险按钮识别仍缺，见 F01、F02 |
| US-008.4：急停 500ms 内终止队列和释放锁 | 协调器取消 job、通道 abort，基础急停测试 | 有取消通路；Binder 和文件写入不可据此保证在期限内停止，列入后续验证 |
| US-009.1–2：APK 来源、元信息审批、安装后权限巡检 | 工具仅接收 apk_path 并调用 installApkJson | 跨模块缺口：未发现下载编排、审批前元信息展示和安装后自动巡检；平台安装器仍会做自身校验 |
| US-009.3：真实逐行 Diff、备份、还原 | 模型提供 diff_summary；独立备份路径与回滚校验 | 备份/恢复有实现；Diff 未由实际原文计算，见 F10 |
| US-010.1：前台会话确认卡 | UI 消费 ApprovalRequested，持久化请求先于事件 | 单请求有实现；同会话并发覆盖，见 F04 |
| US-010.2：后台红点、通知、点通知直达会话 | `AgentHostService` 发通知，抽屉读取 pendingApprovalId | 通知直达未消费参数，应用前后台未更新，见 F05 |
| US-010.3：完整参数、风险级别、倒计时拒绝 | gate 预览与网关 30 秒 timeout | 自动超时有测试；确认卡无可见倒计时/风险等级，同域允许无 UI 入口，见 F04、F10、F12 |
| US-011.1–3：前提上下文、技能按需加载、历史裁剪 | `AppContainer`、`ContextAssembler`、`SkillLoader` | 有基础实现；本轮只核对缓存/持久化接口，不验收整体上下文质量 |
| US-011.4：生产写入并复用 Room 缓存 | 仓储支持 put，组装器调用 lookup | 生产无写入调用，见 F09 |
| 非功能：消息、子任务记录、审计、缓存、配置落库 | 七张表、UI 写入、Room 适配器、SharedPreferences 配置 | 审计与部分正文可持久化，其余存在断点，见 F08、F09、F12 |
| CI：core 单测、Room 单测、APK 构建及报告 | `.github/workflows/ci.yml` | 命令和报告归档已接入；39 项既有报告通过，不代表本表所有需求通过 |
| CM：发行 APK 签名和封版版本 | `app/build.gradle.kts`、工作流 | 仓库缺少发行签名装配和发行校验，见 F14 |

## 已确认的遗漏

P1 表示应优先处理的安全、数据或核心业务问题；P2 表示功能完整性和交付问题。这里的优先级用于安排修复，不是漏洞利用验证结论。

### F01 · P1：危险控件点击没有动态升级风险

- 依据：US-008.3、接口文档的 `ui_tap` LOW/HIGH 规则。
- 代码：`BuiltinToolCatalog.kt:371` 的 `ui_tap` 固定 LOW；`ToolExecutionGateway.kt:50` 只检查屏幕敏感标记、密码节点和前台包，没有识别点击目标的“删除 / 卸载 / 付款”等动作。
- 影响：在未被识别为敏感页的普通应用页面，危险按钮仍走只读自动放行分支，默认模式也可能不出现确认卡。
- 建议：以实际屏幕节点和点击位置判定动作风险，确认后重新核对目标；坐标与节点对应不明时停止或请求人工确认。当前 `UiNode` 只有中心坐标，准确命中还需底层提供边界信息。
- 建议牵头：安全模块，协同底层和 UI。补回归：普通点击放行，删除/卸载点击请求审批，拒绝/超时无注入。

### F02 · P1：解析失败会返回“读屏成功”，关键词输入框脱敏不完整

- 代码：`ShizukuUserService.kt:265` 在 `runCatching` 中解析 XML，但忽略失败结果，末尾固定构造 `UiNodeTree(ok = true)`；空树也没有有效性校验。网关只检查 `screen.ok`，会把此类结果当作可用安全观测。
- 另一个断点：关键词匹配会设置 sensitive，但节点文本仅在 `isPassword` 为真时遮罩；`ui_read_screen` 也仅按 isPassword 遮罩。没有 password 属性的验证码/CVV 输入框可能返回明文内容。
- 建议：解析失败返回明确错误；区分合法无节点页面与不可用观测；关键词识别出的敏感输入内容同样脱敏。
- 建议牵头：底层成员，安全模块核对契约。现有测试给的是已经构造好的 Mock 树，没有测试 Android XML 解析器。

### F03 · P1：门控验证的目标与实际 shell 命令不总是同一边界

- 代码：`BuiltinToolCatalog.kt:117`、`:137`、`:196`、`:321` 等直接把路径或包名拼入 shell 字符串；部分双引号包裹不足以保证内容仅作为参数处理。网关检查的是原始目标字符串，没有对这些只读工具实施统一参数校验。
- 原始命令工具把整段 command 当 target，`BlacklistPolicy` 只做目标路径/包名比较，不能证明整条命令遵守黑名单；HIGH 审批也不等于硬黑名单已验证。
- 影响：只读工具的 LOW 分类以及“一键完全授权仍保留硬边界”的承诺缺少统一的执行层保障。
- 建议：结构化命令使用严格参数校验和统一安全传参；原始命令另行设计可执行范围和不可覆盖的策略边界。不以增加几个字符串匹配替代命令策略。
- 建议牵头：安全模块与底层成员共同处理。本轮没有运行构造命令或尝试越权。

### F04 · P1：同会话并发审批会覆盖，单条清理也可能影响其他请求

- 代码：`AgentCore.kt:280` 可以并发运行多个子任务；`ConsoleUiStateHolder.kt:158` 按 sessionId 仅保存一个请求；`AgentRuntimeCoordinator.kt:102`、`:201` 也只有一个 slot.pendingApprovalId。
- 不同目标的写锁互不阻塞，因此两个子任务可以同时等待审批；后一个会覆盖前一个的界面详情。一个请求结束时又将 slot 编号清空；PR #31 新增的拒绝/超时清理也按会话直接移除，可能清掉另一条仍有效的请求。
- 建议：按 approvalId 保存每个请求，并以 sessionId 维护队列/集合；裁决、超时、通知和卡片清理都绑定具体请求编号。运行态由全部未决请求推导。
- 建议牵头：安全模块，协同运行时和 UI。需要补同会话跨目标双审批、相互独立超时/拒绝的测试；现有测试只覆盖单条等待。

### F05 · P1：后台审批的前后台识别和通知直达没有闭环

- 代码：`foregroundSessionId` 仅在 `ConsoleUiStateHolder.kt:77`、`:220` 赋值，未发现随 Activity 前后台生命周期清空或恢复；服务据此决定是否发后台审批通知。
- `AgentHostService.kt:74` 写入 EXTRA_SESSION_ID；`MainActivity` 没有读取该参数，也没有处理 onNewIntent 路由。仅打开应用不能保证选中等待审批的会话。通知裁决后亦未见按 approvalId 主动撤销旧通知。
- 影响：应用已退后台但仍被识别为前台会话时，可能没有待审批通知；点击通知后可能仍停留在其他对话。
- 建议牵头：UI/宿主成员，安全模块联调。需覆盖冷启动通知、已有 Activity 接收通知、超时后点击旧通知。

### F06 · P1：加密存储失败静默改为明文保存

- 代码：`EncryptedKeyStore.kt:17` 的 getOrElse 使用普通 SharedPreferences；设置页仍显示“已加密保存配置”。
- 影响：违反 US-002.1 和数据安全非功能要求，且用户无法获知实际存储失败；不能将应用私有目录等同于密钥加密。
- 建议：加密存储不可用时返回可处理错误并停止持久化密钥；显式处理已存在 fallback 数据，迁移成功后再清除旧副本。不要生成或提交真实密钥。
- 建议牵头：持久化/安全模块，协同 UI。现有 Room 测试没有覆盖 KeyStore 故障。

### F07 · P1：切换服务商/地址会沿用旧 API Key

- 代码：`MainConsoleScreen.kt:829` 复制当前 profile 仅改预设、baseUrl、modelId，保留 id，并在 `:836` 将 currentApiKey 一起保存；设置页 `:148` 更换预设时也未清理 apiKey。`LlmClient.kt:97`、`:175` 把非空密钥写入所选端点的 Authorization 头。
- 影响：切换服务商后，后续对话或测试连接会把上一服务商的密钥发送到新地址。这里只确认代码路径，没有发起任何网络请求或证明真实密钥曾外发。
- 建议：方案与密钥按独立 ID 绑定；切换已保存方案加载该方案密钥，改变服务商/主机时清空或要求重新配置，取消操作保留原有效配置。
- 建议牵头：持久化/安全模块与模型配置 UI 成员。使用虚构密钥和本地假 HTTP 服务做回归。

### F08 · P1：历史正文持久化没有达到完整会话/子任务持久化要求

- 代码：`ConsoleUiStateHolder.kt:280` 只写 role/content 等基础列，三个 JSON 元数据列使用空数组默认值；SubAgentUpdated 仅更新内存列表，SkillLoaded 未落库。StateChanged 未同步数据库状态，SessionEntity 的子任务数和待审批编号常采用默认值。
- `selectSession` 只重建界面消息；`AgentRuntimeCoordinator` 没有导入历史的方法，重启后对旧 sessionId 发消息会创建 history 为空的 SessionSlot。因此“历史可显示”不能证明“智能体记得之前的对话”。
- 会话和消息写入为独立 DAO 调用、外层 runCatching 吞错；并行的 IO 写入和删除没有会话级顺序保障。可能发生写入失败无提示、旧状态覆盖新状态或删除后迟到写入重建记录，属于调用结构上的竞争风险，尚未用运行测试复现。
- 建议：由持久化仓储统一保存消息元数据、执行轨迹、状态和恢复；明确恢复后的任务状态，不把旧 RUNNING 当作任务仍活着；会话/消息事务化并串行处理同会话写删，错误可观察。
- 建议牵头：持久化模块，协同运行时成员。先补冷启动续聊、子任务恢复、写入失败和写删交错回归。

### F09 · P2：决策缓存没有生产写入，签名也不足以区分实体

- 代码：`ContextAssembler.kt:44` 只有 lookup；`CachedToolDecision` 的生产构造仅出现在仓储反序列化，put 仅有仓储定义/转发，没有业务调用；也未找到生产 evictExpired 调用。测试是手工预置缓存，不证明实际对话会生成缓存。
- 此外 `:42` 的上下文签名只有 API、UID 和 mentions 数量；同一句话引用不同包名/目录、但引用数量相同，会得到同一缓存键。当前无生产写入限制了实际影响，接入写入前必须一起修正。
- 建议：明确可缓存对象、生成时机、TTL、清理触发点和目标状态失效规则；缓存只辅助计划，复用后仍过门控。签名包含真实实体及相关配置/状态，而不是只计数。
- 建议牵头：持久化/缓存模块，协同上下文成员。

### F10 · P1：确认预览缺少实际 Diff、删除规模和完整信息保证

- 代码：`ToolExecutionGateway.kt:64` 直接采用参数 diff_summary；`MutationAudit` 对文件只采集存在性，没有读取原文生成差异；`DefaultSafetyGate.kt:186` 有差异摘要时会省略完整参数分支。
- 删除流程没有在审批前计算待删清单和字节数。`PlainApprovalCard` 不显示明确风险等级和剩余秒数，仅在展开时显示 previewDetail；自动超时本身已实现。
- 影响：可以存在“模型摘要与实际写入内容不一致”，用户无法凭确认卡核对真实变更。没有 diff_summary 时仍允许申请写入，也没有计算逐行 Diff 的兜底。
- 建议：从真实文件和 new_content 计算审批预览并绑定版本；删除清单和规模来自设备读取；预览完整展示影响信息。倒计时按运行时创建时间推导，不能由页面重新计时。
- 建议牵头：安全模块与底层/UI。补实际内容与摘要不一致、缺失摘要、拒绝/超时不写入、预览期间目标变化的测试。

### F11 · P2：审计记录超过六条后没有界面入口执行旧记录回滚

- 代码：`AuditSnapshotDao.getRecent` 固定 LIMIT 30，`SettingsScreen.kt:311` 又 take(6)，没有查看全部/分页入口；工具卡日志也没有携带可交互的 snapshotId。已有记录不等于用户可以找到它。
- 建议：增加可按会话/时间查询的完整审计入口或分页；支持核对原始值、执行结果和恢复结果，再触发可用恢复动作。现有独立审计保留策略可以继续使用。
- 建议牵头：UI 成员，持久化模块提供查询。

### F12 · P2 / 设计口径待统一：技能与部分安全配置仅停留在结构层

- 代码：`AppContainer.kt:61` 仅从 assets 装载技能，生产未调用 SkillDao；没有技能导入/持久开关流程。全自动授权保存在 SharedPreferences，尚不符合早期“配置全部 Room”的文字要求。
- 旧 `ConfigModals.kt:150` 的 readOnlyAutoAllow 仅本地 remember，保存时没传出；当前主屏实际使用 SettingsScreen，该旧弹窗无生产调用，因此不能把旧开关当成当前界面已实现的功能。
- 中风险同域允许虽有领域枚举和 gate 分支，但当前卡片只提供 DENY / ALLOW_ONCE；也未提供受保护包配置管理。
- 建议：结合后续设置页收口设计，明确哪些配置仍在交付范围。保留的功能应连通 Room/策略仓储、设置和网关；取消的能力应修改旧文档，不能以不可达组件算已完成。
- 建议牵头：持久化/安全模块与 UI，范围变更由组长确认。

### F13 · P2：模型激活与多方案管理缺少完整业务约束

- 代码：`AppContainer.kt:158`–`:160` 分别 upsert、setActive、写密钥；没有 Room 事务将前两步合在一起。导出 schema 的 isActive 索引非唯一，getActive 用 LIMIT 1 没有稳定选择规则。
- 本轮在内存 SQLite 按导出 schema 建表后，连续插入两个 isActive=1 的方案均成功，查询计数为 2。这证明约束允许该状态，不证明普通串行操作必然产生该状态。
- 当前设置和快捷切换复制同一 profile ID，没使用 getAll 展示保存方案列表，普通操作更接近覆盖单一配置；这是 US-002.2 的业务缺口。
- 建议：模型参数保存/激活事务化，明确唯一激活项与故障补偿；方案新增、选择、删除均操作独立 ID，并与 F07 的密钥绑定一起设计。
- 建议牵头：持久化模块与配置 UI。

### F14 · P2：CI 已覆盖 Debug，但发行签名/版本交付未配置

- 代码：`app/build.gradle.kts:16`–`:22` 仍是 versionCode=1、versionName=0.4.0-dev，release 没有 signingConfig；未发现发行签名装配脚本。CI 仅执行 core 单测、app Debug 单测和 assembleDebug，上传的是 Debug APK。
- 结论：当前 CI 可以支撑开发分支验证，不能作为“发行签名 APK 已交付”的证据；外部是否有人手工签过包，本轮没有证据。
- 建议：用受保护的发布环境和外部注入的签名材料配置 Release 构建、签名验证及封版版本，私钥不入库。没有签名材料时可先提交可审阅配置，但不声称正式包已生成。
- 附带改进：push 只覆盖 main/dev/feat/fix，新建 codex/docs/release 分支只有发向 dev/main 的 PR 才触发；schema 被生成归档，但 CI 没有比较导出结果与已提交版本以阻止结构漂移。这两项是工程改进，不能误报为 PR 完全没有 CI。
- 建议牵头：CM/CI，组长提供发布安排及签名材料管理。

## 需要继续设计或验证的风险

以下内容有代码依据，但不作为已经运行复现的缺陷或新增硬性需求。

1. **旧快照覆盖后续有效变更**：`AuditRecoveryService` 只检查 APPLIED、目标匹配和恢复计划，没有核对当前状态是否仍等于该次操作后的预期值。独立备份避免了互相覆盖备份，但不等于支持无冲突地任意顺序撤销。建议定义撤销顺序或前置状态校验，并记录回滚时间/结果；现有记录仅更新状态。
2. **中断不等于没有执行**：PR #31 把重启遗留 PENDING 标记 FAILED，取消时也标记 FAILED；如果远端变更已完成而结果尚未入库，当前只允许 APPLIED 撤销的规则会隐藏恢复入口。应区分“确定未执行”与“结果未知”，重新读取目标状态后再决定恢复选项。不能把 FAILED 向用户解释为手机一定未变更。
3. **急停与路径别名边界**：取消协程和杀活动 shell 进程不能单独证明同步 Binder 文件写入已停止；路径策略目前是词法规范化，没有实际解析文件系统链接/别名。需要专门设计和自动化验证，真实命令耗时、ROM 行为和权限差异留待真机阶段。当前没有可支持 100ms/500ms 结论的端到端计时证据。

## 文档口径和既有测试证据

- 后续产品设计第 6 节、智能体专章 16.7.5、使用手册 3.3 已明确一键完全授权；不能仅按旧“高危逐次确认”要求把该功能删掉。但接口文档仍称 raw shell 强制逐条确认，需明确该类工具是否属于完全授权的豁免范围，再统一描述和测试。
- 旧产品设计称运行时还没有自动审批计时；PR #31 已新增网关超时。应更新为“运行时已有计时、界面可见倒计时仍缺”。
- 测试文档中出现 `file_disk_usage`、`ui_swipe`，本代码基线注册的实际工具名为 `file_stat_storage`、`ui_gesture_key`。应核对当时录屏/安装包对应版本，而不是以历史 PASS 覆盖当前代码缺口。
- 本轮重读此前下载的 JUnit XML：core 为 **33 项**、Room 为 **6 项**，均为 **0 failures / 0 errors / 0 skipped**，共 **39 项**。其中新增安全集成用例 11 项，Room 用例 6 项。
- XML 来自此前获取的 [PR #31 CI 运行](https://github.com/jiangyulin1/se-group-project/actions/runs/50635462222)。本轮重新请求该运行元数据遇到 TLS handshake timeout；因此这里报告的是已保存报告复核，不声称本轮重新构建成功。
- 测试覆盖的是已构造的安全树、单请求审批、模拟权限返回、Room 升级/持久化等。未覆盖 Android XML 解析失败、危险按钮识别、同会话双审批、后台通知路由、密钥故障/跨主机切换、生产缓存写入、冷启动上下文导入和完整发行构建。

## 后续处理顺序

| 顺序 | 工作包 | 建议牵头与协作 | 无真机也能进行的验收 |
| --- | --- | --- | --- |
| 1 | 密钥保存失败与跨服务商隔离（F06、F07） | 持久化/安全 + 配置 UI | 假存储故障、虚构密钥、本地假端点证明旧密钥不跨主机发送 |
| 2 | 危险点击、读屏有效性与命令边界（F01–F03） | 安全 + 底层 | 解析坏 XML、关键词输入框、危险节点、参数传递与不可覆盖门控测试 |
| 3 | 审批队列、后台路由和可信预览（F04、F05、F10） | 安全 + 运行时/UI | 同会话双审批互不覆盖、真实 Diff、通知参数路由、统一倒计时 |
| 4 | 完整历史、生产缓存、配置业务闭环（F08、F09、F12、F13） | 持久化 + 智能体/UI | 关闭重开后续聊、轨迹还原、写删交错、实际产生缓存、配置事务回归 |
| 5 | 审计可访问性与恢复语义（F11、三项设计风险） | 持久化/安全 + UI/底层 | 超六条仍可找到记录、旧快照冲突拒绝、结果未知的状态处理 |
| 6 | 发行配置和文档核准（F14、文档口径） | CM + 组长/测试成员 | 可审阅 Release 配置、版本口径和构建验证；实际签名产物依赖团队提供材料 |

本轮已完成需求核对和遗漏登记。修复工作、团队范围确认、PR 评审合并和真机验收均未因此自动完成，Issue #5 不应仅因现有测试全绿而被认定为全部责任已结束。

## 主要代码入口

以下行号对应本文基线，后续修改后应以类名/方法名重新定位。

- [物理实体](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/data/PersistenceEntities.kt) / [DAO](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/data/PersistenceDaos.kt) / [迁移](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/data/DatabaseMigrations.kt)
- [持久化适配器](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/data/RoomStores.kt) / [审批仓储](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/data/RoomApprovalRecordStore.kt) / [密钥存储](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/data/EncryptedKeyStore.kt)
- [门控](../../core/src/main/kotlin/io/github/jiangyulin1/dsonandr/core/safety/SafetyGate.kt) / [执行网关](../../core/src/main/kotlin/io/github/jiangyulin1/dsonandr/core/agent/ToolExecutionGateway.kt) / [状态采集与恢复](../../core/src/main/kotlin/io/github/jiangyulin1/dsonandr/core/safety/MutationAudit.kt)
- [工具目录](../../core/src/main/kotlin/io/github/jiangyulin1/dsonandr/core/tools/BuiltinToolCatalog.kt) / [底层服务](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/channel/ShizukuUserService.kt) / [通道](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/channel/ShizukuChannel.kt)
- [运行时](../../core/src/main/kotlin/io/github/jiangyulin1/dsonandr/core/agent/AgentRuntimeCoordinator.kt) / [子任务编排](../../core/src/main/kotlin/io/github/jiangyulin1/dsonandr/core/agent/AgentCore.kt) / [状态托管](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/runtime/ConsoleUiStateHolder.kt)
- [装配与配置保存](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/runtime/AppContainer.kt) / [主界面](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/ui/MainConsoleScreen.kt) / [设置页](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/ui/SettingsScreen.kt)
- [后台通知](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/service/AgentHostService.kt) / [Activity](../../app/src/main/kotlin/io/github/jiangyulin1/dsonandr/ui/MainActivity.kt) / [上下文与缓存](../../core/src/main/kotlin/io/github/jiangyulin1/dsonandr/core/agent/ContextAssembler.kt)
- [CI](../../.github/workflows/ci.yml) / [构建与版本](../../app/build.gradle.kts) / [Room 测试](../../app/src/test/kotlin/io/github/jiangyulin1/dsonandr/data/PersistenceDatabaseTest.kt) / [安全集成测试](../../core/src/test/kotlin/io/github/jiangyulin1/dsonandr/core/SafetyIntegrationTest.kt)
