---
id: storage-clean
slash: /存储清理
title: 存储与 Android/data 清理规范
trigger: 扫描手机文件夹、分析大文件占用与清理缓存残留
tools: file_list, file_stat_storage, file_read_text, file_delete
---
1. 必须先调用 `file_stat_storage` 与 `file_list` 输出目录体积分布，向用户展示待清理路径清单及占用大小。
2. 严禁未经清单核对直接发起 `file_delete`；非 Root (UID 2000) 环境下不得访问 `/data/data` 私有目录。
3. 对于用户配置文件或个人文档，优先提示而非删除。
