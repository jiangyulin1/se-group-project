---
id: perm-audit
slash: /权限审计
title: 应用权限与 AppOps 审计规范
trigger: 排查或修改应用运行时权限、剪贴板、后台唤醒与停用状态
tools: app_perm_inspect, app_perm_set, app_op_set, app_toggle_enabled
---
1. 执行任何权限修改前，必须先调用 `app_perm_inspect` 确认目标包名当前运行时权限与 AppOps 状态。
2. 优先使用 `app_op_set`（如 `READ_CLIPBOARD`、`RUN_ANY_IN_BACKGROUND`）精细收紧权限，仅在确有冗余常驻需求时才建议 `app_toggle_enabled`。
3. 严禁修改系统核心组件（SystemUI、Settings）及支付类应用，每次写入操作必须留存审计快照以支持一键回滚。
