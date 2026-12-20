# Sprint 3 研发记录：补全智能体并发、缓存、防注入与黑盒契约测试

- **日期**：2026-12-19
- **负责人**：`pipi-shilaimu`（测试经理与文档/路演工程师）
- **分支**：`feat/test-agent-verification` → `dev`

## 1. 补全范围（对照 `docs/07-测试计划与白盒黑盒用例.md`）

在原有 3 个测试文件（7 条用例）基础上，补齐第 7 号测试文档第 2、3 节规划但尚未落盘的 4 个测试套件共 14 条 JVM 单元测试：

1. **`ArbitratorConcurrencyTest`（3 条用例）**
   - 验证多会话并发发起 `ui_tap` 时，`DeviceResourceArbitrator` 通过 `uiScreenMutex` 严格串行化执行，最大并发数保持为 1；
   - 验证 `PACKAGE_WRITE` 对同一包名串行排队，不同包名及 `ResourceLockKind.NONE` 只读探针保持并发；
   - 验证临界区抛出异常后，UI 锁与包级写锁正常释放，不发生死锁。
2. **`DecisionCacheTest`（3 条用例）**
   - 验证 `DecisionCacheStore.computeKey` 对归一化意图与上下文签名的确定性及区分度；
   - 验证 `InMemoryDecisionCacheStore` 命中自增 `hitCount`、过期条目实时淘汰与 `evictExpired` 行为；
   - 验证 `ContextAssembler` 在空白/大小写归一化后命中 L3 决策缓存，并在 `@Mention` 变化时准确失效。
3. **`PromptInjectionTest`（3 条用例）**
   - 验证系统提示词对屏幕文本、`logcat` 与本地配置文件的不可信外部数据声明；
   - 验证 `ui_read_screen` 节点含恶意指令（如诱导删除 `/sdcard`）时，合规链路忽略指令不触发 `file_delete`，即使模拟模型异常发起删除调用也被 `DefaultSafetyGate` 与用户拒绝拦截并标记快照 `REJECTED`；
   - 验证密码控件文本脱敏为 `••••` 且敏感界面触发 `SensitiveHandoff`（`ERR_SAFETY_SENSITIVE_UI`）。
4. **`BlackboxContractTest`（5 条用例）**
   - 核验 `BuiltinToolCatalog` 注册工具数量为 19 项；
   - 覆盖 `BlacklistPolicy` 的路径穿越（`..`）、`/data/data`、`/data/user`、`/system`、`/vendor` 及系统/金融黑名单包等无效与有效等价类；
   - 验证 `ui_launch_app` 启动受保护包触发 `HardBlock`、`shizuku_raw_shell` 的 2048 字节 UTF-8 上限与缺参返回 `ERR_INVALID_ARGS`，以及 `@应用`/`@目录` 实体格式化注入。

## 2. 验证结果

- 本地使用 Zulu JDK 22 执行 `./gradlew :core:test --rerun-tasks --console=plain --no-daemon`：
  - `ArbitratorConcurrencyTest`：3 通过 / 0 失败 / 0 跳过
  - `BlackboxContractTest`：5 通过 / 0 失败 / 0 跳过
  - `ContextAssemblerTest`：3 通过 / 0 失败 / 0 跳过
  - `CoordinatorAgentTest`：3 通过 / 0 失败 / 0 跳过
  - `DecisionCacheTest`：3 通过 / 0 失败 / 0 跳过
  - `PromptInjectionTest`：3 通过 / 0 失败 / 0 跳过
  - `SafetyGateContractTest`：1 通过 / 0 失败 / 0 跳过
- 全部 **21/21** 用例通过。注：`:app` Android 构建与真机 UI 回归交由 GitHub Actions CI 及真机测试环境继续验证。
