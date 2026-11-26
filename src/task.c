#include "task.h"

#include <stdio.h>
#include <string.h>

static const char *const STATUS_TEXT[] = {
    "ok", "任务表已满", "参数非法", "任务不存在", "文件读写失败"
};

static const char *const PRIORITY_TEXT[] = {"低", "中", "高"};

const char *task_status_text(int status)
{
    int idx = -status;
    if (status == TASK_OK) return STATUS_TEXT[0];
    if (idx < 1 || idx >= (int)(sizeof STATUS_TEXT / sizeof STATUS_TEXT[0]))
        return "未知错误";
    return STATUS_TEXT[idx];
}

const char *task_priority_name(task_priority priority)
{
    if (priority < TASK_PRIO_LOW || priority > TASK_PRIO_HIGH) return "未知";
    return PRIORITY_TEXT[priority];
}

int task_priority_parse(const char *text, task_priority *out)
{
    static const char *const ALIASES[][2] = {
        {"低", "low"}, {"中", "normal"}, {"高", "high"}
    };
    int i;

    if (text == NULL || out == NULL) return 0;
    for (i = 0; i < 3; i++) {
        if (strcmp(text, ALIASES[i][0]) == 0 ||
            strcmp(text, ALIASES[i][1]) == 0) {
            *out = (task_priority)i;
            return 1;
        }
    }
    return 0;
}

void taskdb_init(taskdb_t *db)
{
    if (db == NULL) return;
    db->count = 0;
    db->next_id = 1;
}

static int is_leap(int year)
{
    return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
}

int task_due_valid(const char *due)
{
    static const int DAYS[12] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    int year = 0, month = 0, day = 0;
    int i;
    int dim;

    if (due == NULL || strlen(due) != 10) return 0;
    for (i = 0; i < 10; i++) {
        if (i == 4 || i == 7) {
            if (due[i] != '-') return 0;
        } else if (due[i] < '0' || due[i] > '9') {
            return 0;
        }
    }
    for (i = 0; i < 4; i++) year = year * 10 + (due[i] - '0');
    for (i = 5; i < 7; i++) month = month * 10 + (due[i] - '0');
    for (i = 8; i < 10; i++) day = day * 10 + (due[i] - '0');

    if (year < 1970 || year > 9999) return 0;
    if (month < 1 || month > 12) return 0;
    dim = DAYS[month - 1];
    if (month == 2 && is_leap(year)) dim = 29;
    return day >= 1 && day <= dim;
}

int taskdb_add(taskdb_t *db, const char *title, const char *due,
               task_priority priority)
{
    task_t *t;
    const char *d;

    if (db == NULL || title == NULL) return TASK_ERR_ARG;
    if (db->count >= TASK_DB_MAX) return TASK_ERR_FULL;
    if (title[0] == '\0') return TASK_ERR_ARG;
    if (strlen(title) >= TASK_TITLE_MAX)   /* 标题过长时提示并截断 */
        fprintf(stderr, "提示: 标题超过 %d 字节，已截断\n", TASK_TITLE_MAX - 1);
    if (priority < TASK_PRIO_LOW || priority > TASK_PRIO_HIGH) return TASK_ERR_ARG;

    d = (due != NULL && due[0] != '\0') ? due : "-";
    if (strcmp(d, "-") != 0 && !task_due_valid(d)) return TASK_ERR_ARG;

    t = &db->items[db->count];
    t->id = db->next_id++;
    t->done = 0;
    t->priority = priority;
    snprintf(t->title, sizeof t->title, "%s", title);
    snprintf(t->due, sizeof t->due, "%s", d);
    db->count++;
    return t->id;
}

const task_t *taskdb_find(const taskdb_t *db, int id)
{
    int i;
    if (db == NULL) return NULL;
    for (i = 0; i < db->count; i++) {
        if (db->items[i].id == id) return &db->items[i];
    }
    return NULL;
}

int taskdb_mark_done(taskdb_t *db, int id)
{
    task_t *t;
    if (db == NULL) return TASK_ERR_ARG;
    for (int i = 0; i < db->count; i++) {
        if (db->items[i].id == id) {
            t = &db->items[i];
            if (t->done) return TASK_OK;  /* 重复标记视为成功 */
            t->done = 1;
            return TASK_OK;
        }
    }
    return TASK_ERR_NOTFOUND;
}

int taskdb_remove(taskdb_t *db, int id)
{
    int i, j;
    if (db == NULL) return TASK_ERR_ARG;
    for (i = 0; i < db->count; i++) {
        if (db->items[i].id != id) continue;
        for (j = i; j < db->count - 1; j++) db->items[j] = db->items[j + 1];
        db->count--;
        return TASK_OK;
    }
    return TASK_ERR_NOTFOUND;
}

int taskdb_load(taskdb_t *db, const char *path)
{
    FILE *fp;
    char line[256];

    if (db == NULL || path == NULL) return TASK_ERR_ARG;
    taskdb_init(db);
    fp = fopen(path, "r");
    if (fp == NULL) return TASK_OK;  /* 文件不存在视为空表 */

    while (fgets(line, sizeof line, fp) != NULL) {
        int id, done, priority;
        char title[TASK_TITLE_MAX];
        char due[TASK_DATE_LEN];
        if (db->count >= TASK_DB_MAX) break;
        if (sscanf(line, "%d\t%d\t%10s\t%d\t %63[^\n]",
                   &id, &done, due, &priority, title) != 5)
            continue;
        if (priority < TASK_PRIO_LOW || priority > TASK_PRIO_HIGH)
            priority = TASK_PRIO_NORMAL;
        task_t *t = &db->items[db->count];
        t->id = id;
        t->done = done ? 1 : 0;
        t->priority = (task_priority)priority;
        snprintf(t->due, sizeof t->due, "%s", due);
        snprintf(t->title, sizeof t->title, "%s", title);
        db->count++;
        if (id >= db->next_id) db->next_id = id + 1;
    }
    fclose(fp);
    return TASK_OK;
}

int taskdb_save(const taskdb_t *db, const char *path)
{
    FILE *fp;
    int i;

    if (db == NULL || path == NULL) return TASK_ERR_ARG;
    fp = fopen(path, "w");
    if (fp == NULL) return TASK_ERR_IO;
    for (i = 0; i < db->count; i++) {
        const task_t *t = &db->items[i];
        fprintf(fp, "%d\t%d\t%s\t%d\t%s\n", t->id, t->done, t->due,
                (int)t->priority, t->title);
    }
    fclose(fp);
    return TASK_OK;
}

void taskdb_stats(const taskdb_t *db, task_stats_t *out)
{
    int i;

    if (out == NULL) return;
    out->total = 0;
    out->done = 0;
    out->undone = 0;
    out->high_undone = 0;
    if (db == NULL) return;

    for (i = 0; i < db->count; i++) {
        const task_t *t = &db->items[i];
        out->total++;
        if (t->done) {
            out->done++;
        } else {
            out->undone++;
            if (t->priority == TASK_PRIO_HIGH) out->high_undone++;
        }
    }
}

/* 显示宽度：ASCII 记 1 列，CJK 等三字节字符记 2 列 */
static int disp_width(const char *s)
{
    int width = 0;
    while (*s != '\0') {
        unsigned char c = (unsigned char)*s;
        if (c < 0x80) { width += 1; s += 1; }
        else if ((c & 0xE0) == 0xC0) { width += 1; s += 2; }
        else if ((c & 0xF0) == 0xE0) { width += 2; s += 3; }
        else { width += 2; s += 4; }
    }
    return width;
}

static void print_cell(const char *s, int width)
{
    int pad = width - disp_width(s);
    fputs(s, stdout);
    while (pad-- > 0) fputc(' ', stdout);
}

void taskdb_print(const taskdb_t *db)
{
    int i, undone = 0;

    if (db == NULL) return;
    print_cell("ID", 4);
    print_cell("状态", 8);
    print_cell("优先级", 8);
    print_cell("截止日期", 12);
    printf("标题\n");
    printf("-----------------------------------------------------------------\n");
    for (i = 0; i < db->count; i++) {
        const task_t *t = &db->items[i];
        char idbuf[16];
        if (!t->done) undone++;
        snprintf(idbuf, sizeof idbuf, "%d", t->id);
        print_cell(idbuf, 4);
        print_cell(t->done ? "已完成" : "待办", 8);
        print_cell(task_priority_name(t->priority), 8);
        print_cell(t->due, 12);
        printf("%s\n", t->title);
    }
    printf("-----------------------------------------------------------------\n");
    printf("共 %d 项，其中待办 %d 项。\n", db->count, undone);
}
