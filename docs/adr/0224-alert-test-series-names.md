# ADR 0224：告警测试 `input_series` 里的指标名必须可溯源到注册指标

## 背景

告警语义测试 `alerts_test.yml` / `alerts_test_long_for.yml` 在 `input_series` 里手写指标名喂给 `promtool`。
现有守卫各管一段，**测试输入序列的指标名没人比对**：

- `check_metric_names.py`（ADR 0141）只扫 `alerts.yml` 与 Grafana 面板 expr；
- `check_metric_labels.py`（ADR 0154）只扫 `alerts.yml` 与面板；
- `check_metric_label_values.py`（ADR 0213）只看带 `label="value"` 的等值 matcher 的取值域，无 matcher 的
  裸指标名不经过它；
- 定时任务计数守卫（ADR 0160）只数 `@Scheduled` 方法数。

`promtool test rules` 对不存在的指标名不报错：它把任意序列名当普通输入序列喂进去。于是：

- 期望「不触发」的用例里，指标名拼错等于喂了空集——告警当然不响，测试假绿；
- 多余的输入序列里残留旧指标名 / 拼写错误与规则无关，测试照样 SUCCESS；
- 代码里指标改名后，`check_metric_names.py` 会因 `alerts.yml` 旧名报红（如果规则也改了名），但测试文件
  里的旧名仍没有任何守卫。

首跑核对：两个测试文件 27 条 `series:` 行、20 个唯一指标名（含内置白名单 `up`）全部可溯源，
**零既有漂移**；价值在让下一次「测试输入序列写错名 / 代码改名漏改测试」必须红。

## 决策

新增第 67 个校验脚本 `scripts/check_alert_test_series.py`（纯标准库，只读），复用
`check_metric_names.py` 的注册点扫描与后缀归一化（ADR 0141 同口径）：

- **R1 指标名可溯源**：两个测试文件里每条 `- series: <name>...` 的 `<name>`（去掉 `{...}` 标签部分），
  `up` 是 Prometheus 内置指标走白名单，其余必须 `yichen_*` 前缀且归一化（剥离 `_total` / `_created` /
  `_sum` / `_count` / `_bucket` / `_info` / `_max` / `_min`）后命中源码里的一个
  `Counter/Gauge/Timer/DistributionSummary.builder` 注册点；
- **R2 外部指标判红**：非 `yichen_*` 且不在白名单的序列名直接报错（防止测试喂了与代码无关的序列）；
- **R3 自证下限（ADR 0165）**：测试文件 ≥ 2 且每个都含 `input_series:` 块（`- input_series:` 也算）、
  序列行 ≥ 20、唯一指标名 ≥ 15、注册指标 ≥ 50；文件缺失或解析不到任何 `series:` 行退出码 2；
  指标名不可溯源退出码 1。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| 测试文件 | 2 个，均含 `input_series:` 块 |
| 序列行 | 27 条（`alerts_test.yml` 25 + `alerts_test_long_for.yml` 2） |
| 唯一指标名 | 20 个（含内置 `up`） |
| 注册指标 | 71 个 |
| 既有不可溯源项 | 0 处 |

## 反向验证

`/tmp/m176_rev.py`，15 段变异 + 基线绿 + 复位后绿（17/17）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 主测试加一条不存在的指标 `yichen_typo_metric` | exit 1 |
| V2 | 主测试把 Outbox 指标名拼错 | exit 1 |
| V3 | long_for 把账本巡检指标名拼错 | exit 1 |
| V4 | 主测试喂外部指标名 | exit 1 |
| V5 | 内置白名单 `up` 拼错成 `up_typo` | exit 1 |
| V6 | 复制一条内置 `up`（正对照） | exit 0 |
| V7 | 测试把 `_total` 后缀去掉（正对照） | exit 0 |
| V8 | 注册点 `yichen.webhook.enabled` 改名 | exit 1 |
| V9 | 主测试加带 `_total` 的错名 | exit 1 |
| V10 | 主测试加记录规则风格的 `yichen_payments:rate` | exit 1 |
| V11 | 去掉 long_for 的 `input_series:` 块 | exit 2 |
| V12 | `MIN_SERIES` 抬到 100 | exit 2 |
| V13 | `MIN_UNIQUE` 抬到 100 | exit 2 |
| V14 | `MIN_REGISTERED` 抬到 999 | exit 2 |
| V15 | 两个文件的 `- series:` 行全部改坏 | exit 2 |

## 关键取舍

- **复用 `check_metric_names.py` 的 `registered_metrics()` / `normalize()`**：不抄第二套注册点扫描与
  后缀剥离规则，代码新增指标或调整后缀口径时两侧一起生效；
- **白名单只有 `up`**：Prometheus 内置指标里当前测试只用 `up`；新增外部指标必须显式加到白名单，
  不按前缀猜测放行；
- **不校验 `values` 格式、`eval_time`、`exp_labels` / `exp_annotations`**：这些由 `promtool test rules`
  做强语义校验（ADR 0140 / 0160 的语义测试），本脚本只补 promtool 不管的「序列名是否存在」；
- **不校验 `input_series` 条数与告警用例映射**：一条序列是否被某个用例真正用到属于语义，不按文本猜。

## 已知限制

- 只扫 `alerts_test.yml` / `alerts_test_long_for.yml` 两个文件；新增告警测试文件需同步加进 `TEST_FILES`
  并把 `MIN_FILES` 一起抬；
- 只看 `- series:` 单行写法，多行或别名字段写法会漏扫——由 `MIN_SERIES` 下限兜底（扫不到即 exit 2）；
- 不校验 `values` 数值与规则阈值是否匹配（语义测试负责），也不校验测试里的注释数字。

## 影响

- 新增第 67 个脚本 `scripts/check_alert_test_series.py`，接进 CI 的 `docs` job
  （紧随 `check_api_doc_outputs.py`）；
- `docs/operations.md` 新增本节说明；脚本总数 66 → 67，登记簿分布 `docs` 31 + `console` 36、
  序号 26–67；
- `.github/workflows/ci.yml` 注释 66 → 67，新增「校验告警测试 input_series 指标名可溯源到注册指标」步骤；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。