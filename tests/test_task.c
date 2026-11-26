#include "task.h"

#include <stdio.h>
#include <string.h>

static int g_total;
static int g_failed;

#define CHECK(cond)                                                       \
    do {                                                                  \
        g_total++;                                                        \
        if (cond) {                                                       \
            printf("  [PASS] %s\n", #cond);                               \
        } else {                                                          \
            g_failed++;                                                   \
            printf("  [FAIL] %s  (line %d)\n", #cond, __LINE__);          \
        }                                                                 \
    } while (0)

static void test_init_and_add(void)
{
    taskdb_t db;
    taskdb_init(&db);
    CHECK(db.count == 0);
    CHECK(db.next_id == 1);
    CHECK(taskdb_add(&db, "整理实验五仓库", "2026-11-20", TASK_PRIO_NORMAL) == 1);
    CHECK(db.count == 1);
    CHECK(strcmp(taskdb_find(&db, 1)->title, "整理实验五仓库") == 0);
    CHECK(strcmp(db.items[0].due, "2026-11-20") == 0);
    CHECK(db.items[0].done == 0);
    CHECK(db.items[0].priority == TASK_PRIO_NORMAL);
}

static void test_priority(void)
{
    taskdb_t db;
    task_priority prio = TASK_PRIO_LOW;
    taskdb_init(&db);
    CHECK(taskdb_add(&db, "评审接口设计", "-", TASK_PRIO_HIGH) == 1);
    CHECK(db.items[0].priority == TASK_PRIO_HIGH);
    CHECK(strcmp(task_priority_name(TASK_PRIO_HIGH), "高") == 0);
    CHECK(strcmp(task_priority_name(TASK_PRIO_LOW), "低") == 0);
    CHECK(task_priority_parse("高", &prio) == 1 && prio == TASK_PRIO_HIGH);
    CHECK(task_priority_parse("low", &prio) == 1 && prio == TASK_PRIO_LOW);
    CHECK(task_priority_parse("normal", &prio) == 1 && prio == TASK_PRIO_NORMAL);
    CHECK(task_priority_parse("urgent", &prio) == 0);
    CHECK(task_priority_parse(NULL, &prio) == 0);
    CHECK(taskdb_add(&db, "非法优先级", "-", (task_priority)7) == TASK_ERR_ARG);
}

static void test_invalid_input(void)
{
    taskdb_t db;
    char long_title[TASK_TITLE_MAX + 8];
    memset(long_title, 'x', sizeof long_title - 1);
    long_title[sizeof long_title - 1] = '\0';
    taskdb_init(&db);
    CHECK(taskdb_add(&db, "", "2026-11-20", TASK_PRIO_NORMAL) == TASK_ERR_ARG);
    CHECK(taskdb_add(&db, NULL, "2026-11-20", TASK_PRIO_NORMAL) == TASK_ERR_ARG);
    CHECK(taskdb_add(&db, "参数校验", "2026-13-01", TASK_PRIO_NORMAL) == TASK_ERR_ARG);
    CHECK(taskdb_add(&db, "参数校验", "2026-02-30", TASK_PRIO_NORMAL) == TASK_ERR_ARG);
    CHECK(taskdb_add(&db, "参数校验", "2026/11/20", TASK_PRIO_NORMAL) == TASK_ERR_ARG);
    CHECK(taskdb_add(&db, "参数校验", "2026-1-1", TASK_PRIO_NORMAL) == TASK_ERR_ARG);
    CHECK(taskdb_add(&db, long_title, "-", TASK_PRIO_NORMAL) == TASK_ERR_ARG);
    CHECK(db.count == 0);
    CHECK(task_due_valid("2024-02-29") == 1);
    CHECK(task_due_valid("2026-02-29") == 0);
    CHECK(task_due_valid(NULL) == 0);
}

static void test_done_remove_find(void)
{
    taskdb_t db;
    taskdb_init(&db);
    CHECK(taskdb_add(&db, "实现任务列表", "-", TASK_PRIO_NORMAL) == 1);
    CHECK(taskdb_add(&db, "实现任务删除", NULL, TASK_PRIO_LOW) == 2);
    CHECK(strcmp(db.items[1].due, "-") == 0);
    CHECK(taskdb_mark_done(&db, 1) == TASK_OK);
    CHECK(db.items[0].done == 1);
    CHECK(taskdb_mark_done(&db, 1) == TASK_OK);
    CHECK(taskdb_mark_done(&db, 99) == TASK_ERR_NOTFOUND);
    CHECK(taskdb_remove(&db, 1) == TASK_OK);
    CHECK(db.count == 1);
    CHECK(taskdb_find(&db, 1) == NULL);
    CHECK(taskdb_remove(&db, 1) == TASK_ERR_NOTFOUND);
}

static void test_save_load_roundtrip(void)
{
    taskdb_t db, loaded;
    const char *path = "build/test_tasks.db";
    taskdb_init(&db);
    CHECK(taskdb_add(&db, "编写 README", "2026-11-18", TASK_PRIO_LOW) == 1);
    CHECK(taskdb_add(&db, "合并 feature 分支", "2026-11-19", TASK_PRIO_HIGH) == 2);
    CHECK(taskdb_mark_done(&db, 1) == TASK_OK);
    CHECK(taskdb_save(&db, path) == TASK_OK);
    CHECK(taskdb_load(&loaded, path) == TASK_OK);
    CHECK(loaded.count == 2);
    CHECK(loaded.next_id == 3);
    CHECK(strcmp(loaded.items[0].title, "编写 README") == 0);
    CHECK(loaded.items[0].done == 1);
    CHECK(loaded.items[0].priority == TASK_PRIO_LOW);
    CHECK(strcmp(loaded.items[1].due, "2026-11-19") == 0);
    CHECK(loaded.items[1].priority == TASK_PRIO_HIGH);
    CHECK(taskdb_load(&loaded, "build/不存在的文件.db") == TASK_OK);
    CHECK(loaded.count == 0);
}

static void test_stats(void)
{
    taskdb_t db;
    task_stats_t st;
    taskdb_init(&db);
    CHECK(taskdb_add(&db, "写需求", "-", TASK_PRIO_HIGH) == 1);
    CHECK(taskdb_add(&db, "画用例图", "-", TASK_PRIO_NORMAL) == 2);
    CHECK(taskdb_add(&db, "写单元测试", "-", TASK_PRIO_HIGH) == 3);
    CHECK(taskdb_mark_done(&db, 2) == TASK_OK);
    taskdb_stats(&db, &st);
    CHECK(st.total == 3);
    CHECK(st.done == 1);
    CHECK(st.undone == 2);
    CHECK(st.high_undone == 2);
    taskdb_init(&db);
    taskdb_stats(&db, &st);
    CHECK(st.total == 0 && st.done == 0 && st.undone == 0 && st.high_undone == 0);
}

static void test_capacity(void)
{
    taskdb_t db;
    int i, last = 0;
    taskdb_init(&db);
    for (i = 0; i < TASK_DB_MAX; i++) {
        last = taskdb_add(&db, "容量测试", "-", TASK_PRIO_NORMAL);
    }
    CHECK(last == TASK_DB_MAX);
    CHECK(db.count == TASK_DB_MAX);
    CHECK(taskdb_add(&db, "溢出", "-", TASK_PRIO_NORMAL) == TASK_ERR_FULL);
}

int main(void)
{
    printf("== campus-task 单元测试 ==\n");
    test_init_and_add();
    test_priority();
    test_invalid_input();
    test_done_remove_find();
    test_save_load_roundtrip();
    test_stats();
    test_capacity();
    printf("\n共 %d 项断言，通过 %d 项，失败 %d 项。\n",
           g_total, g_total - g_failed, g_failed);
    return g_failed == 0 ? 0 : 1;
}
