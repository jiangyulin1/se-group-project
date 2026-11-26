CC      ?= cc
CFLAGS  ?= -std=c11 -O2 -Wall -Wextra -Wpedantic -Iinclude
BUILD   := build
SRC     := src/task.c
BIN     := $(BUILD)/campus-task
TESTBIN := $(BUILD)/test_task

.PHONY: all test demo clean

all: $(BIN)

$(BUILD):
	@mkdir -p $(BUILD)

$(BIN): $(SRC) src/main.c include/task.h | $(BUILD)
	$(CC) $(CFLAGS) -o $@ src/main.c $(SRC)

$(TESTBIN): $(SRC) tests/test_task.c include/task.h | $(BUILD)
	$(CC) $(CFLAGS) -o $@ tests/test_task.c $(SRC)

test: $(TESTBIN)
	@./$(TESTBIN)

demo: $(BIN)
	@rm -f build/demo.db
	@CAMPUS_TASK_DB=build/demo.db ./$(BIN) add "搭好团队仓库骨架" --due 2026-11-18 --prio 高
	@CAMPUS_TASK_DB=build/demo.db ./$(BIN) add "完成分支与合并练习" --due 2026-11-19 --prio 中
	@CAMPUS_TASK_DB=build/demo.db ./$(BIN) add "邀请组员加入仓库" --due 2026-11-21 --prio 低
	@CAMPUS_TASK_DB=build/demo.db ./$(BIN) done 1
	@CAMPUS_TASK_DB=build/demo.db ./$(BIN) list

clean:
	rm -rf $(BUILD) tasks.db
