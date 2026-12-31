# ADR 0225：API 文档其余限额与配置默认值必须与配置和代码常量一致

## 背景

ADR 0222 的 `check_api_doc_limits.py` 只守住 `docs/api.md` 里八组限流 / 请求体 / 区间 / 分页上限，
并在「已知限制」里点名了其余手写运营数字。它们与配置和代码是两份独立事实，改配置或改代码常量不会
让文档跟着变，任何构建都不会失败：

- 人工结案备注「0–512 字」与撤销原因「1–512 字」——`ManualReviewService.NOTE_MAX`；
- 补账 / 红冲入口等锁上限「默认 3000ms」与退款回写等锁上限「默认 3000ms」——`application.yml`
  中两个同名叶子键 `lock-timeout-ms`（分别在 `yichen.console.ledger` 与 `yichen.refund` 下）；
- 运营总览人工介入窗口「默认 24」——`yichen.console.overview.manual-action-window-hours`；
- 账本一致性巡检 `limit`「默认 200、上限 1000」——`ConsoleBillingController.ledgerIntegrity` 的
  `@RequestParam(defaultValue)` 与 `QueryRanges.requireRange`；
- 差异工单批量处理 `ids`「1..200」与 `remark`「1..200 字」——`MAX_BATCH_TICKETS` 与
  `ReconciliationService.REMARK_MAX_LENGTH`；
- 重跑前后差异对比「明细每组最多 200 条」——`ReconciliationServiceImpl.RERUN_DETAIL_LIMIT`；
- 逾期订阅宽限期「默认 7 天」——`yichen.billing.past-due.grace-days`。

## 决策

新增第 68 个校验脚本 `scripts/check_api_doc_remaining_limits.py`（纯标准库，只读），九段：

- **R1 结案备注上限**：`docs/api.md`「，备注 0–N 字」的 N == `ManualReviewService.NOTE_MAX`；
- **R2 撤销原因上限**：「撤销原因必填 1–N 字」的 N == 同一 `NOTE_MAX`；
- **R3 账本入口等锁上限**：`` `yichen.console.ledger.lock-timeout-ms`，默认 Nms `` 的 N == 同名
  yml 嵌套键默认值；
- **R4 退款回写等锁上限**：`` `yichen.refund.lock-timeout-ms`，默认 Nms `` 的 N == 同名 yml 默认值；
- **R5 人工介入窗口**：`` `yichen.console.overview.manual-action-window-hours`（默认 N， `` 的 N ==
  同名 yml 默认值；
- **R6 账本巡检分页**：`（默认 N、上限 M，支付链与退款链各算）` 的 N / M ==
  `ConsoleBillingController.ledgerIntegrity` 的注解默认值与 `requireRange` 上限；
- **R7 批量工单区间**：`ids 去重后 1..N，`remark` trim 后 1..M 字` 的 N / M ==
  `ConsoleReconciliationController.MAX_BATCH_TICKETS` 与 `ReconciliationService.REMARK_MAX_LENGTH`；
- **R8 重跑对比明细上限**：`明细每组最多 N 条` 的 N == `ReconciliationServiceImpl.RERUN_DETAIL_LIMIT`；
- **R9 逾期宽限期默认**：`` `yichen.billing.past-due.grace-days`（默认 N 天） `` 的 N == 同名 yml 默认值。

九个文案锚点各必须恰好命中 1 次；yml 默认值按嵌套路径解析（不能按叶子键名找——`lock-timeout-ms`
有两个同名键，按叶子键会解析退化）；Java 常量支持 `static final int` 与接口 `int` 常量。任一来源
解析不到或命中多处退出码 2，文档数字不一致或锚点数量不对退出码 1。自证下限（ADR 0165）：
锚点 ≥ 9、数字断言 ≥ 11；全部一致但低于下限退出码 2。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| 文案锚点 | 9 组，均恰好 1 次 |
| 数字断言 | 11 个，全部一致 |
| 结案备注 / 撤销原因 | 0–512 / 1–512 字 |
| 等锁上限 | 账本 3000ms、退款 3000ms |
| 人工窗口 / 逾期宽限 | 24 小时 / 7 天 |
| 账本巡检 / 批量工单 / 重跑明细 | 200/1000 / 200·200 / 200 |

## 反向验证

`/tmp/m177_rev.py`，18 段变异 + 基线绿 + 复位后绿（20/20）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 文档备注上限 512→511 | exit 1 |
| V2 | 文档撤销原因 512→256 | exit 1 |
| V3 | yml 账本等锁上限 3000→5000 | exit 1 |
| V4 | yml 退款等锁上限 3000→1000 | exit 1 |
| V5 | yml 人工介入窗口 24→12 | exit 1 |
| V6 | 控制器账本巡检默认 200→100 | exit 1 |
| V7 | 控制器账本巡检上限 1000→500 | exit 1 |
| V8 | `MAX_BATCH_TICKETS` 200→100 | exit 1 |
| V9 | `REMARK_MAX_LENGTH` 200→150 | exit 1 |
| V10 | `RERUN_DETAIL_LIMIT` 200→50 | exit 1 |
| V11 | yml 逾期宽限期 7→14 | exit 1 |
| V12 | 追加重复备注锚点 | exit 1 |
| V13 | 删除逾期宽限锚点 | exit 1 |
| V14 | 删除 `NOTE_MAX` 常量 | exit 2 |
| V15 | 改坏 yml 锁键 | exit 2 |
| V16 | 改坏控制器方法签名 | exit 2 |
| V17 | 删除 `REMARK_MAX_LENGTH` 常量 | exit 2 |
| V18 | `MIN_ANCHORS` 抬高 | exit 2 |

## 关键取舍

- **yml 按嵌套路径解析，不按叶子键名**：`yichen.console.ledger.lock-timeout-ms` 与
  `yichen.refund.lock-timeout-ms` 叶子都叫 `lock-timeout-ms`，按叶子会命中两处并误报解析退化；
- **控制器方法体按 `\n    }` 截断**：`ConsoleBillingController` 多个方法都有
  `@RequestParam(defaultValue = ...)` 与 `requireRange`，固定窗口会扫到下一个方法（R6 会解析出 2 处）；
- **常量正则同时接受接口常量**：`ReconciliationService.REMARK_MAX_LENGTH` 是接口里的
  `int REMARK_MAX_LENGTH = 200;`，没有 `static final` 修饰符；
- **沿用 ADR 0222 的「明确锚点」原则**：只匹配明确指向配置键 / 常量 / 控制器方法体的短句，不扫
  `docs/api.md` 全文所有数字——「默认 200」等裸数字在多处出现，猜语义会制造误报；
- **不纳入 `docs/api.md` 的其它示例值（如 `limit=20`、`limit=50`）**：那些是示例而非契约上限，改动
  示例不应阻塞构建；本脚本只守会被调用方当作容量 / 分页口径的数字。

## 已知限制

- 只覆盖 ADR 0222 遗留清单里业务含义明确、能落到单一来源的九组；`docs/api.md` 里仍有散落的描述性
  数字（例如示例请求、错误码表里的数字）不纳入；
- 只认 `docs/api.md` 的这九个句式，措辞被改写会命中 0 次（exit 1）而不是自动跟随；
- 不校验 `docs/api.md` 对配置语义的散文描述（如 `<= 0` 关闭、`grace-days <= 0` 只统计不取消），
  那属于配置读取行为与测试覆盖范围。

## 影响

- 新增第 68 个脚本 `scripts/check_api_doc_remaining_limits.py`，接进 CI 的 `docs` job
  （紧随 `check_alert_test_series.py`）；
- `docs/operations.md` 新增本节说明并同步脚本总数 67 → 68、分布 `docs` 31 → 32 + `console` 36、
  序号 26–68；ci.yml 注释 67 → 68；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。
