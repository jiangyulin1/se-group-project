---
id: pkg-deploy-patch
slash: /部署改写
title: 应用安装、权限自检与配置文件 Diff 改写
trigger: 下载或安装 APK 服务、安装后校验权限并直接抓取配置文件修改
tools: pkg_download_install, app_perm_inspect, app_perm_set, file_read_text, file_patch_apply
---
1. 执行 `pkg_download_install` 安装 APK 后，必须自动调用 `app_perm_inspect` 检查缺失的运行时或后台权限并列出建议项。
2. 修改配置文件前，先通过 `file_read_text` 获取原文并构造精确的行级变更说明 `diff_summary`。
3. 调用 `file_patch_apply` 时由系统生成 `.bak` 备份并在确认后原子写回。
