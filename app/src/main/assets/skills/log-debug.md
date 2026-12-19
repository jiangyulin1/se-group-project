---
id: log-debug
slash: /日志排错
title: 应用日志抓取与纯 Shizuku 界面联合排错
trigger: 抓取 logcat 崩溃堆栈、查看前台 Activity 或模拟点击复现页面问题
tools: debug_read_logcat, debug_top_activity, debug_meminfo, ui_launch_app, ui_read_screen, ui_tap, ui_input, ui_gesture_key
---
1. 联合界面调试时，先调用 `ui_launch_app` 拉起目标应用，再通过 `ui_read_screen` 读取编号控件树按需点击进入目标页面。
2. 若注入事件被拒绝，检查设备前提中关于 HyperOS「USB调试（安全设置）」的提示并告知用户。
3. 遇到密码、验证码或支付界面立即停止自动操作交还人工；完成复现后调用 `debug_read_logcat` 按包名与 `E/F` 级别过滤定位原因。
