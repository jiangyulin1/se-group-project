# 需求遗漏修复跟踪

基线：`6afe940`，原始核对记录见 [需求审计](carmi-mi-requirements-audit.md)。修复分支 `codex/requirements-remediation`，目标 `dev`，草稿 [PR #32](https://github.com/jiangyulin1/se-group-project/pull/32)，关联 [Issue #5](https://github.com/jiangyulin1/se-group-project/issues/5)。本文只覆盖 Room、SafetyGate 与 CI 的修复和必要的运行时/UI/通道联调，不表示全项目验收完成。

## 遗漏逐项处理

下表的“已实现”表示代码及对应自动回归已纳入本 PR；真实手机和团队操作的边界列在文末。测试源码统一位于 [core 测试目录](../../core/src/test/kotlin/io/github/jiangyulin1/dsonandr/core) 与 [app 测试目录](../../app/src/test/kotlin/io/github/jiangyulin1/dsonandr/data)。

| 编号 | 实现与业务结果 | 对应自动回归 |
| --- | --- | --- |
| F01 | UiSafetyGuard 以控件边界判断危险/未知点击，升为高风险强确认，批准后重读界面指纹 | ToolBoundaryTest、SafetyIntegrationTest |
| F02 | UiTreeParser 对坏 XML/空树/不可识别页返回失败，敏感页的可编辑内容遮罩，输入前实际读屏 | UiTreeParserTest、ToolBoundaryTest |
| F03 | ShellArguments 校验/引用、规范路径重查、RawShellPolicy 受限语法和结构化写入映射，拒绝未知 shell | ToolBoundaryTest、BlackboxContractTest、PathInspectorTest |
| F04 | PendingApprovalQueue 以 approvalId 管理并发，一次性裁决、独立期限，UI 从完整 StateFlow 恢复 | ApprovalQueueTest、SafetyIntegrationTest |
| F05 | Activity 生命周期标记前台，初始 Intent/onNewIntent 跳转，通知以完整请求编号区分并按完成撤销 | ApprovalQueueTest、ApprovalNotificationTest；实际通知跳转待手机 |
| F06 | 加密失败停止保存、无明文回退；仅在加密提交成功后移除旧副本，错误不含凭据 | CredentialAndProfileTest |
| F07 | 密钥绑定服务源（scheme/host/有效端口），跨源清空；HTTP 禁止自动重定向，拒绝 URL 用户信息/查询参数 | ModelEndpointTest、本地 HTTP 假端点、CredentialAndProfileTest |
| F08 | 运行时统一保存消息/引用/技能/子任务/状态；数据库重开续聊，事务化写删，拒绝迟到写入，错误可见 | SessionPersistenceTest、PersistenceDatabaseTest |
| F09 | 生产生成 60 秒计划参考和 5 秒观测缓存；签名区分实体/历史/模型等，写入和恢复失效、过期清理 | ProductionCacheTest、DecisionCacheTest、ContextAssemblerTest |
| F10 | 真实文件 Diff/删除清单/总字节数、完整参数、风险和倒计时；批准后版本校验，守护端检查写入和原子替换 | FilePreviewAndRecoveryTest、PathInspectorTest、SafetyIntegrationTest |
| F11 | 审计支持游标分页、会话筛选、详情及 UNKNOWN 可逆记录恢复，取消原六条展示限制 | PolicySkillsAndAuditTest、PersistenceDatabaseTest |
| F12 | v3 app_settings 保存安全策略；技能启动加载/开关/全文/文件导入形成生产调用链，内置保护不可删除 | PolicySkillsAndAuditTest、PersistenceDatabaseTest |
| F13 | 模型独立保存/切换/删除；先写独立密钥版本再事务保存/激活，SQL 失败保留旧密钥；删除清理失败排队重试 | CredentialAndProfileTest、PersistenceDatabaseTest |
| F14 | CI 跑 core/Room/Release 构建、schema 漂移、包名/版本/体积、临时证书签名与错误证书拒绝；正式材料独立注入 | CI、test_verify_apk.py、verify_database_schemas.py、verify_apk.py、verify_signing_pipeline.py |

## 三项设计风险与数据影响

1. 恢复前必须匹配原值或该次变更的预期值，避免旧快照覆盖新修改；备份内容摘要和恢复后原值均核对，成功才写 ROLLED_BACK、核验结果及 rolledBackAt。FilePreviewAndRecoveryTest/SafetyIntegrationTest 覆盖冲突与恢复失败。
2. 已发起写入但没有核实结果，以及重启遗留 PENDING，记 UNKNOWN。可逆 UNKNOWN 记录可以重新读取状态后恢复；不能将取消解释为手机未改变。取消前/执行后的不同状态由 FilePreviewAndRecoveryTest/SafetyIntegrationTest 覆盖。
3. 规范路径解析后重查保护目录；文件系统写操作共享锁，写入还在守护端验证版本。ToolBoundaryTest、ArbitratorConcurrencyTest、文件预览测试覆盖模拟路径与互斥。急停真实耗时尚未测量。

Room 从 v2 升至 v3，共八表；保留 v1→v2→v3 无损迁移链。新增 app_settings 和模型激活触发器，旧重复激活状态先修复；不支持的降级明确失败，不清空数据库。模型密钥继续独立加密保存，不进入 Room。旧未引用密钥版本作为加密残留保留，删除方案时清理。

PrivilegedChannel/AIDL 新增 resolvePathJson、inspectPathJson、writeFileWithBackupCheckedJson，UiNode 新增可空边界，AuditStatus 新增 UNKNOWN，审批事件新增完成事件。应用和守护端需同步升级，旧 unchecked 写入不再获准。原始 shell 的任意执行能力收紧为可检查语法，此项是明确的接口行为变更。

## 验证证据

- 中间完整回归 [50641674036](https://github.com/jiangyulin1/se-group-project/actions/runs/50641674036)：core 51 + app 24，共 75 项，0 failure/error/skipped。该结果只代表当时提交。
- [22338e2 回归](https://github.com/jiangyulin1/se-group-project/actions/runs/50644884311) 的 JUnit XML 已复核：core 52 + app 26，共 78 项，0 failure/error/skipped；另 6 项脚本单测通过。schema、Debug/Release 构建和未签名包检查通过；该次流水线在签名输出解析处失败，不记完整 CI 通过。
- 最终分支的完整结果以 [PR #32 Checks](https://github.com/jiangyulin1/se-group-project/pull/32/checks) 的对应提交为准；必须核对构建/schema/包体/签名各步骤及 core 两个 job 全部通过，不能仅凭上述 JUnit 数量判断流水线成功。正式发行证书尚未由团队配置，CI 的临时签名测试不等同于正式发行。
- 本机执行 Python 校验脚本单测 6 项通过，工作流 YAML/Python 语法和 git diff --check 已检查；本机缺少可用 JDK，Gradle 构建采用 GitHub Actions 证据。

## 文档与合并

已对齐 [数据库](../04-数据库设计.md)、[产品](../02-产品功能与界面设计.md)、[协议](../05-接口与工具协议设计.md)、[智能体](../06-智能体设计专章.md)、[测试](../07-测试计划与白盒黑盒用例.md)、[使用手册](../09-软件使用手册.md) 与 [发行配置](../CM-release.md)。历史 v1.0.2 真机 PASS 保留为历史记录，未转记为本轮验证。

截至本轮核对，#29、#30、#31 仍未合并；#32 包含其前置提交。建议先后 Review #29→#30→#31→#32，合入 dev 时逐项核对最终树和 CI。涉及数据库/核心接口，按 CONTRIBUTING 由组长/架构师 Review；不自行合并自己的 PR，不因测试通过自动关闭 Issue #5。

## 后续验收与已知边界

- 真机另行安排：前后台/通知/旋转、多会话、Shizuku/AIDL 兼容性、实际写回和恢复、输入脱敏/接管、设备密钥服务与硬件支持、急停时限。本轮不声称满足 100ms/500ms 的端到端指标。
- 正式发行还需团队设置 release 环境保护并提供正式私钥与公开证书指纹，核准版本后构建/安装验收。配置已提供，不创建替代正式密钥，不触发正式发布。
- 进程硬终止时只能恢复最近已持久化的流式进度；旧任务和审批不会自动续跑。只读观测缓存会标注年龄，可能短暂落后于外部变化，安全探针不缓存。
- 删除/安装没有通用恢复；恢复入口不保证最终成功，备份不自动清理，缺少新增校验字段的旧快照可能需要人工核验。
- 原审计列明的跨模块事项（模型工具调用兼容性/首字节耗时、APK 下载与元信息/安装后巡检、整体上下文质量）仍需对应负责人处理；本 PR 未据此宣布全项目完成。
