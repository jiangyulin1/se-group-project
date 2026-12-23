# Wa1Wai 可核验协作记录索引

- **维护人**：`Wa1Wai`（GitHub ID `206104026`）
- **整理日期**：2026-12-23
- **用途**：集中列出 Wa1Wai 在 `ds-on-andr` 仓库中的提交、Pull Request、Review 与合入状态，便于协作者和课程评审在仓库内直接核验。

## 1. 作者身份关联

以下提交的 GitHub API `author.login` 均为 `Wa1Wai`，作者 ID 为 `206104026`：

| 提交 | 内容 | 当前包含分支 |
| --- | --- | --- |
| `f649a62` | Shizuku AIDL 边界与 19 项工具契约核验 | `dev`、`main` |
| `37538c3` | 修复大输出阻塞与并发急停遗漏 | `dev`、`main` |
| `b25e103` | 悬浮窗豁免与 Android 16 适配说明 | `docs/shizuku-v1-verify`（PR #35，待合入） |

## 2. Wa1Wai 提交的 Pull Request

| PR | 内容 | 状态 |
| --- | --- | --- |
| #10 | Shizuku AIDL 与工具契约核验 | 已合入 `dev`；由 Wa1Wai 自行合入，原始记录无人工 Approve |
| #20 | 大输出管道阻塞与并发急停修复 | 已由 `jiangyulin1` 合入；`pipi-shilaimu` 与 `jiangyulin1` 均已 Approve |
| #35 | Shizuku 悬浮窗豁免与 Android 16 终版核验 | 开放中；CI 已通过，等待人工 Review 与合入 |

链接：

- https://github.com/jiangyulin1/se-group-project/pull/10
- https://github.com/jiangyulin1/se-group-project/pull/20
- https://github.com/jiangyulin1/se-group-project/pull/35

## 3. Wa1Wai 提交的实名 Review

| PR | Review 状态 | 核验内容 |
| --- | --- | --- |
| #7 | APPROVED | 需求、UML 与智能体专章 |
| #11 | APPROVED | UI 输入、审批与急停文档 |
| #12 | APPROVED | Room 与 SafetyGate |
| #14 | APPROVED | Shizuku 通道与守护实现 |
| #29 | APPROVED | 七张 Room 表设计文档 |
| #30 | APPROVED | Room v1→v2 无损迁移 |
| #31 | APPROVED | 审批持久化与快照回滚 |
| #32 | APPROVED | Room v3、受限命令、密钥与发行校验 |
| #33 | APPROVED | 交付文稿、测试数量与引用 |
| #34 | CHANGES_REQUESTED | 会话状态机与运行时迁移不一致 |
| #36 | APPROVED | 欢迎页文案、组件注释与点击回调 |

Review 直达链接：

- https://github.com/jiangyulin1/se-group-project/pull/7#pullrequestreview-6414149454
- https://github.com/jiangyulin1/se-group-project/pull/11#pullrequestreview-6423171211
- https://github.com/jiangyulin1/se-group-project/pull/12#pullrequestreview-6423171365
- https://github.com/jiangyulin1/se-group-project/pull/14#pullrequestreview-6423171502
- https://github.com/jiangyulin1/se-group-project/pull/29#pullrequestreview-6462814698
- https://github.com/jiangyulin1/se-group-project/pull/30#pullrequestreview-6462815369
- https://github.com/jiangyulin1/se-group-project/pull/31#pullrequestreview-6462553497
- https://github.com/jiangyulin1/se-group-project/pull/32#pullrequestreview-6462554201
- https://github.com/jiangyulin1/se-group-project/pull/33#pullrequestreview-6462823808
- https://github.com/jiangyulin1/se-group-project/pull/34#pullrequestreview-6462842335
- https://github.com/jiangyulin1/se-group-project/pull/36#pullrequestreview-6462871240

## 4. 可见性说明

- 本仓库为 GitHub Private 仓库。只有仓库协作者或被授权的课程评审账号可以查看上述提交、PR 和 Review。
- 仓库外人员无法通过公开 GitHub 页面核验这些记录；如需外部评审，应由仓库管理员邀请评审账号，或使用课程要求允许的离线导出材料。
- 本索引只汇总真实 GitHub 记录，不替代 PR 页面、提交页面和 Review 页面本身。
