#ifndef CAMPUS_TASK_H
#define CAMPUS_TASK_H

#include <stddef.h>

/* 状态码：成功返回非负值，失败返回负值 */
#define TASK_OK            0
#define TASK_ERR_FULL     -1   /* 任务表已满 */
#define TASK_ERR_ARG      -2   /* 参数非法 */
#define TASK_ERR_NOTFOUND -3   /* 任务不存在 */
#define TASK_ERR_IO       -4   /* 文件读写失败 */

#define TASK_TITLE_MAX 64      /* 标题缓冲区大小（含结尾 '\0'） */
#define TASK_DATE_LEN  11      /* "YYYY-MM-DD" + '\0' */
#define TASK_DB_MAX    128     /* 单文件最多任务数 */

/* 任务优先级：数值越大越紧急 */
typedef enum {
    TASK_PRIO_LOW    = 0,
    TASK_PRIO_NORMAL = 1,
    TASK_PRIO_HIGH   = 2
} task_priority;

typedef struct {
    int           id;                     /* 任务编号，从 1 开始递增 */
    char          title[TASK_TITLE_MAX];  /* 任务标题 */
    char          due[TASK_DATE_LEN];     /* 截止日期 "YYYY-MM-DD"，"-" 表示未设置 */
    int           done;                   /* 0 未完成，1 已完成 */
    task_priority priority;               /* 优先级 */
} task_t;

typedef struct {
    task_t items[TASK_DB_MAX];
    int    count;                 /* 当前任务数 */
    int    next_id;               /* 下一个可分配的编号 */
} taskdb_t;

/* 初始化空的任务表 */
void taskdb_init(taskdb_t *db);

/* 新增任务，成功返回任务编号，失败返回负的状态码 */
int taskdb_add(taskdb_t *db, const char *title, const char *due,
               task_priority priority);

/* 按编号把任务标记为已完成 */
int taskdb_mark_done(taskdb_t *db, int id);

/* 按编号删除任务 */
int taskdb_remove(taskdb_t *db, int id);

/* 按编号查找任务，未找到返回 NULL */
const task_t *taskdb_find(const taskdb_t *db, int id);

/* 校验日期字符串是否为合法的 "YYYY-MM-DD" */
int task_due_valid(const char *due);

/* 返回状态码对应的中文说明 */
const char *task_status_text(int status);

/* 优先级的显示名称与解析：parse 成功返回 1，失败返回 0 */
const char *task_priority_name(task_priority priority);
int task_priority_parse(const char *text, task_priority *out);

/* 任务统计结果 */
typedef struct {
    int total;        /* 任务总数 */
    int done;         /* 已完成数 */
    int undone;       /* 待办数 */
    int high_undone;  /* 高优先级待办数 */
} task_stats_t;

/* 统计任务完成情况，out 为空时直接返回 */
void taskdb_stats(const taskdb_t *db, task_stats_t *out);

/* 从文本文件加载 / 保存任务表，成功返回 TASK_OK */
int taskdb_load(taskdb_t *db, const char *path);
int taskdb_save(const taskdb_t *db, const char *path);

/* 以表格形式打印任务表 */
void taskdb_print(const taskdb_t *db);

#endif /* CAMPUS_TASK_H */
