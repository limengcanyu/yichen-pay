# ADR 0221：告警注解里的阈值、窗口与持续时间必须与规则一致

## 背景

`deploy/observability/alerts.yml` 每条告警的 `annotations.summary` 与 `annotations.description`
是告警触发后值班第一眼看到的话，里面写着一批「这条告警按什么口径响」的数字：

- `YichenOutboxPendingStuck` 的 summary「超过 15 分钟」对应 `expr` 阈值 `900` 秒；
- `YichenChannelErrors` 的 summary「10 分钟内渠道错误超过 10 次」对应窗口 `[10m]` 与阈值 `10`；
- `YichenLedgerIntegrityBlind` 的 summary「连续 26 小时」对应 `for: 26h`；
- `YichenLockTimeouts` 的 summary「10 分钟内等行锁超时超过 20 次」对应窗口 `[10m]` 与
  阈值记录规则 `vector(20)`；
- `YichenAppDown` 的 description「连续 2 分钟」对应 `for: 2m`；
- `YichenRefundProcessingStuck` 的 description「默认超时 60 秒的 5 倍」对应
  `application.yml` 的 `yichen.refund.processing-timeout-seconds` 默认值 60 与 `expr` 阈值 `300`。

现有守卫都没看这层文案：ADR 0218（`check_alert_doc_facts.py`）只比对 `docs/operations.md` 的
告警表，`promtool test rules` 只验规则语义。把规则阈值从 50 改成 80、把 `for: 2m` 改成
`for: 5m`、把退款超时默认值从 60 改成 90，告警就按新口径响了，而注解仍写着旧数字——值班按
旧口径判断，且没有任何构建会红。

首跑实测：16 条告警的注解数字与规则 / 配置**当前全部一致**（零既有漂移），价值在让下一次
「只改规则或只改配置」必须红。

## 决策

新增第 64 个校验脚本 `scripts/check_alert_annotation_facts.py`（纯标准库），四段：

- **R1 summary 数字**：每条告警 `summary` 里的每个数字（可带单位 秒 / 分钟 / 小时 / 天 / 条 / 次），
  带时长单位的按秒比较，其余按数字比较，必须命中该条告警的聚合窗口（展开记录规则后 expr 的
  每个 `[N单位]`）、`for` 或业务阈值（`> N` / `>= N` / `== N` 等，0 与 1 是开关边界不算；
  `> scalar(记录规则)` 按记录规则的 `vector(N)` 解析——与 ADR 0218 同口径）；
- **R2 description 连续时长**：description 里出现的「连续 X 分钟」必须等于该告警的 `for`，
  没有 `for` 的告警不得出现；
- **R3 description 默认超时倍数**：description 里出现的「默认超时 A 秒的 B 倍」必须满足 A 等于
  `yichen.refund.processing-timeout-seconds` 在 `application.yml` 的默认值，且 A × B 等于该告警
  的业务阈值；
- **R4 注解完整性与自证下限（ADR 0165）**：每条告警必须同时有非空 `summary` 与
  `description`；告警 ≥ 14、双注解齐备 ≥ 14、带数字的 summary ≥ 6、数字断言 ≥ 10、
  description 连续时长 ≥ 1、默认超时倍数 ≥ 1。规则或配置解析退化、缺
  `processing-timeout-seconds` 默认值、`scalar` 指向的记录规则不是 `vector(N)` 时退出码 2；
  业务不一致退出码 1；全部一致但数量低于下限退出码 2。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| 告警 / 双注解齐备 | 16 / 16 |
| 带数字的 summary | 8 条 / 12 处断言 |
| description 连续时长 / 默认超时倍数 | 1 处（`YichenAppDown`）/ 1 处（`YichenRefundProcessingStuck`） |
| 既有不一致 | 0 处 |

## 反向验证

变异逐段断言退出码与命中串（`/tmp/m173_rev.py`，17 段变异 + 基线绿 + 复位后绿）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | summary 阈值 50→80（`YichenOutboxDeadBacklog`） | exit 1 / R1 |
| V2 | summary 窗口 10 分钟→5 分钟（`YichenChannelErrors`） | exit 1 / R1 |
| V3 | summary 次数 10→20（`YichenChannelErrors`） | exit 1 / R1 |
| V4 | summary「15 分钟」写成等价「900 秒」（正对照） | exit 0 |
| V5 | description 连续 2 分钟→5 分钟（`YichenAppDown`） | exit 1 / R2 |
| V6 | description 默认超时 60 秒→30 秒 | exit 1 / R3 |
| V7 | description 5 倍→6 倍 | exit 1 / R3 |
| V8 | `application.yml` 默认值 60→90 | exit 1 / R3 |
| V9 | expr 阈值 50→80 | exit 1 / R1 |
| V10 | expr `for: 2m`→`5m` | exit 1 / R2 |
| V11 | 阈值记录规则 `vector(20)`→`vector(30)` | exit 1 / R1 |
| V12 | 删掉一条 summary 注解 | exit 1 / R4 |
| V13 | 删掉一条 description 注解 | exit 1 / R4 |
| V14 | 删掉 `processing-timeout-seconds` 配置 | exit 2 |
| V15 | 记录规则不是 `vector(N)` | exit 2 |
| V16 | 删掉一条 expr 行 | exit 2 |
| V17 | 数字 summary 低于下限 | exit 2 |

## 关键取舍

- **只校验可判定的句式**：summary 的数字统一按规则事实比对；description 不做全文数字扫描
  （正文里有 `/actuator/health`、`5xx`、`ADR 0172 的 R7/R8` 这类非事实数字），只识别
  「连续 X 时长」与「默认超时 A 秒的 B 倍」两种明确指向规则 / 配置的句式，避免误报。
- **时长允许等价写法**：与 ADR 0218 一致，`900` 阈值写成「15 分钟」、`86400` 写成「24 小时」、
  窗口 `[10m]` 写成「10 分钟」都按秒比较，不强迫文案改成生硬数字。
- **记录规则阈值复用同一口径**：`YichenLockTimeouts` 的 `scalar(yichen:lock_timeouts:threshold)`
  解析成 `vector(N)` 的数字，避免把记录规则表达式当普通字面量漏掉。
- **配置默认值是第二来源**：退款超时描述里的「60 秒」既对 `application.yml` 默认值，也对
  5 倍后的规则阈值，改任一侧都会红。

## 已知限制

- 不校验 `annotations` 里的非数字描述是否与规则语义一致（如「按 DEAD 过滤」是否仍正确）；
- 不校验 `labels`（severity 等）与 `docs/operations.md` 的处置说明；
- 只解析单行 `summary` / `description` 与单行 `expr`；若未来注解改成多行 YAML 块需要扩展解析；
- 不覆盖 `docs/api.md` 正文里的限额数字与复述的脚本输出。

## 影响

- 新增第 64 个校验脚本 `scripts/check_alert_annotation_facts.py`，接进 CI 的 `docs` job
  （紧随 `check_alert_doc_facts.py`）；
- `docs/operations.md` 新增本节说明；脚本总数 63 → 64，登记簿分布 `docs` 28 + `console` 36、
  序号 26–64；
- `.github/workflows/ci.yml` 注释 63 → 64，新增「校验告警注解数字与规则和配置一致」步骤；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。