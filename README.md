# campus-task

《软件工程》课程大作业仓库的代码骨架，同时作为实验五“Git 分支及标签管理”的练习对象。
项目用 C11 编写，是一个把任务保存在文本文件里的小型命令行待办管理器。

## 一键运行

```bash
make          # 编译，产物为 build/campus-task
make test     # 运行单元测试
make demo     # 用一份临时数据库跑一遍增、改、查
./build/campus-task list
./build/campus-task stats
```

## 常用命令

```bash
./build/campus-task add "完成实验五报告" --due 2026-11-20 --prio 高
./build/campus-task list
./build/campus-task stats
./build/campus-task done 1
./build/campus-task rm 1
```

任务默认保存在当前目录的 `tasks.db`，可用环境变量 `CAMPUS_TASK_DB` 指定其他路径：

```bash
CAMPUS_TASK_DB=build/demo.db ./build/campus-task list
./build/campus-task stats
```

## 目录结构

| 路径 | 说明 |
| --- | --- |
| `include/task.h` | 对外接口与数据结构定义 |
| `src/task.c` | 任务表核心实现（增删改查、校验、持久化） |
| `src/main.c` | 命令行入口，负责参数解析与错误提示 |
| `tests/test_task.c` | 单元测试（共 65 项断言） |
| `docs/CONTRIBUTING.md` | 分支、提交、评审与标签约定 |
| `Makefile` | 构建与测试入口 |

## 数据格式

`tasks.db` 每行一条任务，字段以制表符分隔：

```
编号<TAB>完成标记<TAB>截止日期<TAB>优先级<TAB>标题
```

优先级取值为 `0`（低）、`1`（中）、`2`（高）。

## 协作约定

分支策略、提交信息格式、代码评审流程与标签命名见 [docs/CONTRIBUTING.md](docs/CONTRIBUTING.md)。
