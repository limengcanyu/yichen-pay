# ADR 0222：API 文档里的限流、请求体与区间 / 分页上限必须与配置和代码常量一致

## 背景

`docs/api.md`「限流与请求体」及趋势 / 退款详情 / 重跑历史 / 价目迁移几段手写着一批运营数字：

- 默认每来源 IP `120` 次/分钟；
- 请求体默认最大 `1 MiB`；
- 商户配额 `YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE` 默认 `0` 关闭；
- 支付趋势与对账趋势都写「默认近 7 天、上限 92 天」；
- 支付详情退款记录最多 `200` 条；
- 重跑历史 `limit` 默认 `20`、上限 `200`；
- 价目迁移历史 `limit` 默认 `20`。

它们与 `application.yml` 默认值、`ConsoleSupport` / `ConsoleQueryRepository` 常量、控制器
`@RequestParam(defaultValue = ...)` / `QueryRanges.requireRange(...)` 上限是两份独立事实：
配置或代码常量改大改小，文档不会跟着变；调用方按旧上限估分页、运维按旧值估容量，任何构建
都不会失败。首跑核对：**8 组 / 11 个数字当前全部一致**（零既有漂移），价值在让下一次
「只改配置或只改代码」必须红。

## 决策

新增第 65 个校验脚本 `scripts/check_api_doc_limits.py`（纯标准库），八段：

- **R1 限流默认**：`默认每来源 IP N 次/分钟` == `yichen.rate-limit.requests-per-minute` 的 yml 默认值；
- **R2 请求体默认**：`请求体默认最大 X (B|KiB|MiB)` 换算成字节 ==
  `yichen.max-request-body-bytes` 的 yml 默认值；
- **R3 商户配额默认**：`YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE`（默认 N 关闭） ==
  `yichen.rate-limit.merchant-requests-per-minute` 的 yml 默认值；
- **R4 支付趋势区间**：`默认近 N 天` 与 `上限 M 天` == `ConsoleSupport.DEFAULT_TREND_DAYS` /
  `MAX_TREND_DAYS`；
- **R5 对账趋势区间**：另一处复述 `空日补 0、默认 N 天、上限 M 天` == 同一对常量（两处必须都跟上）；
- **R6 退款明细上限**：`按创建时间倒序，最多 N 条` == `ConsoleQueryRepository.REFUND_DETAIL_LIMIT`；
- **R7 重跑历史分页**：`rerun-logs?...（limit 默认 N、上限 M）` == `ConsoleReconciliationController`
  `listRerunLogs` 的 `@RequestParam(defaultValue = ...)` 与 `requireRange("limit", limit, 1, M)`；
- **R8 价目迁移历史分页**：表格行 `limit 默认 N` == `ConsolePlanController` `listMigrations` 的
  `@RequestParam(defaultValue = ...)`。

八个文案锚点各必须恰好命中 1 次（0 次＝措辞被改或句子被删、2 次＝复制了一份）；任一源配置 /
Java 常量 / 控制器方法解析不到或命中多处退出码 2，文档数字与来源不一致或锚点数量不对退出码 1。
自证下限（ADR 0165）：锚点 ≥ 8、数字断言 ≥ 10；全部一致但低于下限退出码 2。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| 文案锚点 | 8 组，各命中 1 次 |
| 数字断言 | 11 个（限流 120、请求体 1 MiB、配额 0、趋势 7/92 ×2、退款明细 200、重跑 20/200、价目迁移 20） |
| 既有不一致 | 0 处 |

## 反向验证

变异逐段断言退出码与命中串（`/tmp/m174_rev.py`，18 段变异 + 基线绿 + 复位后绿）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 文档限流 120→60 | exit 1 / R1 |
| V2 | yml 限流默认 120→60 | exit 1 / R1 |
| V3 | 文档请求体 1 MiB→2 MiB | exit 1 / R2 |
| V4 | 文档 1 MiB→1024 KiB（正对照） | exit 0 |
| V5 | yml 请求体默认翻倍 | exit 1 / R2 |
| V6 | 文档商户配额默认 0→5 | exit 1 / R3 |
| V7 | 文档支付趋势默认 7→14 | exit 1 / R4 |
| V8 | 文档对账趋势上限 92→90 | exit 1 / R5 |
| V9 | `MAX_TREND_DAYS` 92→90 | exit 1 / 常量 |
| V10 | 文档退款明细 200→100 | exit 1 / R6 |
| V11 | `REFUND_DETAIL_LIMIT` 200→100 | exit 1 / R6 |
| V12 | 文档重跑默认 20→50 | exit 1 / R7 |
| V13 | `listRerunLogs` 上限 200→500 | exit 1 / R7 |
| V14 | 文档价目迁移默认 20→30 | exit 1 / R8 |
| V15 | `listMigrations` 默认 20→30 | exit 1 / R8 |
| V16 | yml 删掉 `requests-per-minute` | exit 2 |
| V17 | `ConsoleSupport` 删掉 `MAX_TREND_DAYS` | exit 2 |
| V18 | 文档复制一份限流句 | exit 1 / 锚点 2 次 |

## 关键取舍

- **限定在可判定的八个句式**：不扫 `docs/api.md` 全文所有数字（正文里还有 `200` 状态码、列宽
  示例 `128 / 200`、`0400` 错误码等非限额数字），只识别明确指向配置 / 常量的句子；
- **字节支持单位换算**：`1 MiB` 与 `1024 KiB` 按字节等价，不强迫文档只能写一种单位；
- **同源常量复述两处都守**：趋势默认 / 上限在支付趋势与对账趋势各写了一遍，两个锚点都检查，
  改常量后只改一处也会红；
- **控制器注解与范围校验直接读源码**：不把 `20 / 200` 抄进脚本常量，代码改默认值或上限脚本跟着变。

## 已知限制

- 不校验 `docs/api.md` 里未纳入的其余数字（人工结案备注 0–512 字、批量工单 1..200、账本巡检
  默认 200 / 上限 1000、单批价目迁移上限等），后续可按同一模式扩段；
- 不校验 `docs/api.md` 末尾复述的 `check_console_api_paths.py` `[OK]` 输出；
- 不校验状态码、时段口径、文案语义与非数字描述；
- 控制器方法按签名 + 固定窗口截取解析，若方法参数超过窗口或签名改名需要同步调整脚本。

## 影响

- 新增第 65 个校验脚本 `scripts/check_api_doc_limits.py`，接进 CI 的 `docs` job
  （紧随 `check_alert_annotation_facts.py`）；
- `docs/operations.md` 新增本节说明；脚本总数 64 → 65，登记簿分布 `docs` 29 + `console` 36、
  序号 26–65；
- `.github/workflows/ci.yml` 注释 64 → 65，新增「校验 API 文档限额数字与配置和代码一致」步骤；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。