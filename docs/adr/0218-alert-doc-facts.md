# ADR 0218：运维文档告警表的触发条件必须与 alerts.yml 一致

## 背景

`docs/operations.md`「告警与处置」表的第二列「触发条件」是值班判断「这条告警什么情况下会响」的
唯一入口，但它与 `deploy/observability/alerts.yml` 是两份独立的事实。既有守卫只守到名字级覆盖：

- `check_alert_coverage.py`（ADR 0140）只查每条告警在表里**有一行**，不看这一行写了什么；
- `promtool test rules`（ADR 0139）只验规则语义，不读文档；
- `check_dashboard_facts.py`（ADR 0215）只比对面板数字阈值与告警阈值，不看文档告警表。

于是改 `alerts.yml` 的阈值、`for` 时长或聚合窗口时，文档表仍写着旧数字——告警按新口径响，
值班照着旧口径等，任何构建都不会失败。三种静默漂移：

- 阈值漂了：规则 `> 50` 改成 `> 80`，文档还写「超过 50 条」；
- 窗口漂了：规则 `[10m]` 改成 `[5m]`，文档还写「10 分钟内」；
- 持续时间漏写或漂了：规则有 `for: 10m` 而文档只写「超过 50 条」不写要等多久，或写错成 5 分钟。

**首跑抓到 6 行触发条件漏写持续时间**：

1. `YichenAppDown`（`for: 2m`）写「抓取失败 2 分钟」，没有「持续」口径；
2. `YichenOutboxPendingStuck`（`for: 5m`、`max_over_time(...[5m])`）写「最老 PENDING 超 900 秒」，
   既漏 `for` 也漏 `max_over_time` 的 5 分钟窗口；
3. `YichenOutboxDeadBacklog`（`for: 10m`）写「DEAD 超过 50 条」；
4. `YichenWebhookBacklogAlerting`（`for: 5m`）写「`backlog.alerting=1`」；
5. `YichenRefundProcessingStuck`（`for: 10m`）写「最老 PROCESSING 超 300 秒」；
6. `YichenReconciliationTicketsOpen`（`for: 10m`）写「最老 OPEN 工单超 24 小时」。

## 决策

新增第 61 个校验脚本 `scripts/check_alert_doc_facts.py`，逐条解析 `alerts.yml`（递归展开记录规则）
与文档告警表的触发行，按秒比较，判定五段：

- **R1 聚合窗口**：每条告警 expr（展开记录规则后）里出现的每个 `[N单位]` 窗口，必须能在文档该行
  「触发条件」里找到等价时长（中文「10 分钟」与代码 `10m` 都认，按秒比较）；
- **R2 持续时长**：规则写了 `for: X` 的告警，文档该行必须**恰好**声明一次「持续 X」且按秒等于规则；
  规则没有 `for` 的告警，文档不得声明「持续 …」（反向同样要红）；
- **R3 业务阈值**：规则里每个业务阈值（`> N` / `>= N` / `== N` 等，0 与 1 是开关/边界取值不算）；
  以及 `> scalar(记录规则)` 引用的 `vector(N)`，必须能在文档该行找到——写成原数字（如 900）或
  等价时长（如 86400 写成「24 小时」）都认；
- **R4 文档表**：每条告警在「告警与处置」表里必须恰好一行（重复行判红），表内不得出现规则里没有的
  告警名；
- **R5 自证下限（ADR 0165）**：告警 ≥ 14、文档表行 ≥ 14、带 `for` 的告警 ≥ 12、带窗口的告警 ≥ 6、
  业务阈值 ≥ 6；规则解析退化（缺 expr、`scalar` 指向的记录规则不是 `vector(N)`）或数量低于下限
  退出码 2，业务不一致退出码 1。

**同轮修法**：6 行触发条件补上「（持续 …）」；`YichenOutboxPendingStuck` 的 5 分钟窗口由同一句
「（持续 5 分钟）」覆盖。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| 告警 / 文档表行 | 16 / 16 |
| 带 `for` 的告警 | 13（无 `for` 的：`YichenChannelErrors`、`YichenRateLimitRejected`、`YichenMerchantQuotaRejected`） |
| 聚合窗口 | 7 条告警有窗口（`OutboxPendingStuck [5m]`、`ChannelErrors [10m]`、`RateLimit [5m]`、`MerchantQuota [5m]`、`AuditWriteFailures [10m]`、`LockTimeouts` 记录规则 `[10m]`、`ScheduledJobFailures [1h]`） |
| 业务阈值 | 8 个（900 / 50 / 300 / 86400 / 10 / 50 / 50 / `vector(20)`） |
| 首跑不一致 | 7 处，落在 6 行（缺「持续」；其中 `OutboxPendingStuck` 另缺窗口） |

## 反向验证

变异逐段断言退出码与命中串（`/tmp/m170_rev.py`，十九段全红 + 基线绿 + 复位后绿）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 文档 `YichenAppDown` 持续 2 分钟 → 3 分钟 | exit 1 / R2 |
| V2 | 文档 `YichenOutboxDeadBacklog` 阈值 50 → 40 | exit 1 / R3 |
| V3 | 文档 `YichenOutboxPendingStuck` 阈值 900 → 800 | exit 1 / R3 |
| V4 | 文档 `YichenRefundProcessingStuck` 阈值 300 → 200 | exit 1 / R3 |
| V5 | 文档 `YichenReconciliationTicketsOpen` 24 小时 → 12 小时 | exit 1 / R3 |
| V6 | 文档 `YichenChannelErrors` 窗口 10 分钟 → 5 分钟 | exit 1 / R1 |
| V7 | 文档 `YichenChannelErrors` 阈值 10 次 → 20 次 | exit 1 / R3 |
| V8 | 文档 `YichenRateLimitRejected` 阈值 50 → 60 | exit 1 / R3 |
| V9 | 文档 `YichenLockTimeouts` `vector(20)` 文案 20 → 30 | exit 1 / R3 |
| V10 | 文档 `YichenLockTimeouts` 持续 5 分钟 → 4 分钟 | exit 1 / R2 |
| V11 | 文档 `YichenLockTimeouts` 记录规则名 `10m` → `5m` | exit 1 / R1 |
| V12 | 文档 `YichenOutboxDeadBacklog` 删「（持续 10 分钟）」 | exit 1 / R2 |
| V13 | 文档 `YichenChannelErrors` 无 `for` 却加「（持续 1 分钟）」 | exit 1 / R2 |
| V14 | `alerts.yml` `YichenOutboxDeadBacklog` 阈值 50 → 80（源变文档不变） | exit 1 / R3 |
| V15 | `alerts.yml` `YichenRefundProcessingStuck` `for: 10m` → `5m` | exit 1 / R2 |
| V16 | `alerts.yml` `YichenChannelErrors` 窗口 `[10m]` → `[5m]` | exit 1 / R1 |
| V17 | `alerts.yml` `vector(20)` → `vector(30)` | exit 1 / R3 |
| V18 | 文档复制一份 `YichenAppDown` 行 | exit 1 / R4 |
| V19 | `alerts.yml` 删掉一条告警的 `expr` 行（解析退化） | exit 2 |

## 关键取舍

- **按秒比较、同时认中文时长与原始 token**：文档是给人读的，写「10 分钟」比写 `10m` 自然；
  但 `YichenLockTimeouts` 的触发条件里本来就引用了记录规则名 `yichen:lock_timeouts:10m`，
  原始 token 里的 `10m` 也是窗口声明。两边都识别，避免逼文档改写成一种固定风格。
- **阈值 0 / 1 不算业务阈值**：`up == 0`、`enabled == 1`、`findings > 0` 这类是布尔边界与启用门，
  中文表里常写成「抓取失败」「启用且差异 > 0」；强行要求写 0 / 1 会把说明文改成公式。
  真正的业务阈值（≥ 2）与 `scalar(vector(N))` 一个都不漏。
- **`for` 必须显式声明**：不写「持续」时「超过 900 秒」既可以理解成立即告警、也可以理解为等 5 分钟，
  这正是首跑 6 行漂移的形态；脚本要求有 `for` 就必须写且只写一个等价时长，没有 `for` 则禁止写。
- **阈值数字与时长数字分开抽取**：文档「10 分钟…超 10 次」里两个 10 语义不同（窗口 vs 阈值）；
  提取阈值候选数字时排除紧跟中文时长单位的数字，否则把阈值改成 20 次仍会被前面的「10 分钟」蒙混
  过关——反向验证 V7 第一轮就抓出了这个判据错，已修正后重跑通过。
- **不检查 `annotations.summary` 文案**：告警摘要也是手写数字（如「超过 15 分钟」「20 次」），
  但那属于规则文件内部的文案，可另起一期统一治理；本期先把值班读的表钉死。

## 已知限制

- 只解析单行 `expr` 与单行 `for`；规则改成多行表达式时需要先扩展解析器（当前 `alerts.yml` 全部单行）；
- 阈值只认字面量数字与 `scalar(记录规则)` 两种形态；将来出现 `> bool 0`、模板变量或跨记录规则算术，
  需要补解析并保留自证下限；
- 文档触发条件里的额外数字（如「10 分钟内…超过 10 次」中的两个 10）不做多余数字反查——只保证规则
  事实都在文档里出现，不禁止解释性数字。

## 影响

- 新增第 61 个校验脚本 `scripts/check_alert_doc_facts.py`，接进 CI 的 `docs` job（紧随
  `check_ops_doc_outputs.py`）；
- `docs/operations.md`：修正 6 行告警触发条件的持续时长，新增本节说明；脚本总数 60 → 61，
  登记簿分布 25 + 36、序号 26–61；
- `.github/workflows/ci.yml` 登记簿注释 60 → 61，新增「校验运维文档告警表触发条件与规则一致」步骤；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。