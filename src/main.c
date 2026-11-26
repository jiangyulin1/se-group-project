#include "task.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static const char *db_path(void)
{
    const char *path = getenv("CAMPUS_TASK_DB");
    return (path != NULL && path[0] != '\0') ? path : "tasks.db";
}

static void usage(void)
{
    printf("用法: campus-task <命令> [参数]\n\n"
           "  add <标题> [--due YYYY-MM-DD] [--prio 低|中|高]   新增任务\n"
           "  list                                            列出全部任务\n"
           "  stats                                           统计完成情况\n"
           "  done <编号>                                     标记任务为已完成\n"
           "  rm <编号>                                       删除任务\n"
           "  help                                            显示本帮助\n\n"
           "任务保存在 tasks.db，可用环境变量 CAMPUS_TASK_DB 指定其他路径。\n");
}

static int parse_id(const char *text)
{
    char *end = NULL;
    long value;
    if (text == NULL) return -1;
    value = strtol(text, &end, 10);
    if (end == text || *end != '\0' || value <= 0 || value > 1000000) return -1;
    return (int)value;
}

static void report(int status)
{
    if (status < 0) {
        fprintf(stderr, "错误: %s (%d)\n", task_status_text(status), status);
        exit(EXIT_FAILURE);
    }
}

int main(int argc, char **argv)
{
    taskdb_t db;
    const char *cmd;
    int status;

    if (argc < 2) {
        usage();
        return EXIT_FAILURE;
    }
    cmd = argv[1];

    if (strcmp(cmd, "help") == 0) {
        usage();
        return EXIT_SUCCESS;
    }

    status = taskdb_load(&db, db_path());
    if (status != TASK_OK) {
        fprintf(stderr, "错误: 无法读取 %s\n", db_path());
        return EXIT_FAILURE;
    }

    if (strcmp(cmd, "add") == 0) {
        const char *due = NULL;
        task_priority prio = TASK_PRIO_NORMAL;
        if (argc < 3) {
            usage();
            return EXIT_FAILURE;
        }
        for (int i = 3; i < argc; i++) {
            if (strcmp(argv[i], "--due") == 0 && i + 1 < argc) {
                due = argv[++i];
            } else if (strcmp(argv[i], "--prio") == 0 && i + 1 < argc) {
                if (!task_priority_parse(argv[++i], &prio)) {
                    fprintf(stderr, "错误: 优先级只能是 低/中/高\n");
                    return EXIT_FAILURE;
                }
            } else {
                fprintf(stderr, "错误: 无法识别的参数 %s\n", argv[i]);
                return EXIT_FAILURE;
            }
        }
        int id = taskdb_add(&db, argv[2], due, prio);
        report(id);
        status = taskdb_save(&db, db_path());
        report(status);
        printf("已新增任务 #%d: %s（优先级%s）\n", id, argv[2],
               task_priority_name(prio));
    } else if (strcmp(cmd, "list") == 0) {
        taskdb_print(&db);
    } else if (strcmp(cmd, "stats") == 0) {
        task_stats_t st;
        taskdb_stats(&db, &st);
        printf("任务统计：共 %d 项，已完成 %d 项，待办 %d 项，高优先级待办 %d 项\n",
               st.total, st.done, st.undone, st.high_undone);
        printf("完成率：%.1f%%\n",
               st.total > 0 ? 100.0 * st.done / st.total : 0.0);
    } else if (strcmp(cmd, "done") == 0) {
        int id = parse_id(argc > 2 ? argv[2] : NULL);
        if (id < 0) {
            usage();
            return EXIT_FAILURE;
        }
        status = taskdb_mark_done(&db, id);
        report(status);
        status = taskdb_save(&db, db_path());
        report(status);
        printf("任务 #%d 已标记为完成\n", id);
    } else if (strcmp(cmd, "rm") == 0) {
        int id = parse_id(argc > 2 ? argv[2] : NULL);
        if (id < 0) {
            usage();
            return EXIT_FAILURE;
        }
        status = taskdb_remove(&db, id);
        report(status);
        status = taskdb_save(&db, db_path());
        report(status);
        printf("任务 #%d 已删除\n", id);
    } else {
        fprintf(stderr, "错误: 未知命令 %s\n", cmd);
        usage();
        return EXIT_FAILURE;
    }

    return EXIT_SUCCESS;
}
