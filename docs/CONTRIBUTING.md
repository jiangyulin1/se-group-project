# ds-on-andr 团队协作与配置管理约定

本文件是《软件工程》课程大作业项目 `ds-on-andr` 的配置管理（CM）约定，所有组员提交代码与文档前请先阅读并遵守。

## 1. 分支模型

| 分支 | 用途 | 生命周期 |
| --- | --- | --- |
| `main` | 随时可编译、单测全过的稳定基线分支，仅接受 `dev` 或紧急 `hotfix/*` 的 PR 合并 | 长期 |
| `dev` | 团队日常集成分支，各成员特性分支自检通过后合并至此联调 | 长期 |
| `feat/<角色>-<主题>` | 新功能开发，例如 `feat/shizuku-channel`、`feat/ui-mention-picker` | 合并后删除 |
| `fix/<问题名>` | 缺陷修复，例如 `fix/appops-rollback-null` | 合并后删除 |
| `docs/<主题>` | 架构、UML 与测试文档更新 | 合并后删除 |
| `release/<版本号>` | 里程碑验收前冻结与真机回归，如 `release/v1.0.0` | 打完标签后删除 |

规则：

1. 任何人不得直接向 `main` 推送，所有合入必须经过 Pull Request 与 GitHub Actions CI 检查。
2. 单个特性分支存活时间不超过 5 天，建议拆分为小粒度 PR，避免大规模冲突。
3. 每天开发前先执行 `git pull --rebase origin dev`，使本地提交基于最新集成分支。

## 2. 提交信息格式

采用 Conventional Commits 规范（`类型(范围): 中文摘要`，摘要不超过 50 字）：

```text
feat(agent): 实现 Skill 按需加载与上下文预算裁剪
feat(shizuku): 完成 UserService AIDL 绑定与 UID 探测
feat(ui): 新增输入框 @应用 与 @目录 联动选择器
fix(safety): 修复系统核心包名拦截正则遗漏问题
docs(uml): 补充 AgentLoop 感知-决策-执行顺序图
test(agent): 增加 MockShizukuChannel 多步工具调用回归用例
chore(ci): 配置 GitHub Actions Gradle 单测与 APK 打包
```

涉及核心接口（`AgentTool`、`PrivilegedChannel`、`Room Entity`）变更时，必须在 PR 正文中注明受影响模块及回归测试结果。

## 3. Pull Request 与代码评审清单

1. PR 标题与提交风格保持一致，并在正文关联对应的 GitHub Issue（如 `Closes #12`）。
2. PR 描述须包含：**改动摘要、自测方式（`./gradlew testDebugUnitTest` 结果或真机 Shizuku 截图）、影响范围**。
3. 至少 1 名组员（涉及核心架构或数据库表结构变更须由组长/架构师）Review 通过后方可合并。
4. 合并 `feat/*` 到 `dev` 推荐使用 **Squash and merge** 保持提交整洁；合并 `dev` 到 `main` 使用 **Create a merge commit** 保留里程碑节点。

## 4. 版本标签约定

| 标签 | 里程碑含义 |
| --- | --- |
| `v0.1.0` | （归档）实验五 `campus-task` 基线 |
| `v0.3.0` | （归档）实验五最终版本 |
| `v0.4.0` | `ds-on-andr` 文档冻结 + Android 工程骨架与配置窗打通 |
| `v0.6.0` | Shizuku 通道 + 文件/权限/调试/UI 点击工具 + `@` 上下文闭环 |
| `v0.9.0` | Room 审计回滚 + `SafetyGate` + 全量 Mock/真机测试通过 |
| `v1.0.0` | 《软件工程》课程终期验收与路演交付版 |

标签使用附注标签（`git tag -a v0.4.0 -m "..."`），发布后不得移动已有标签。
