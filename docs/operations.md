# 运维手册：指标、告警与排障

本文是运行态的唯一说明：指标含义、告警阈值、收到告警后的第一步动作。新增指标或告警必须同步本文。
设计取舍见 [ADR 0029](adr/0029-observability-alerting.md)。

## 本地启动观测栈

```bash
docker compose --profile observability up -d --build
```

| 组件 | 地址 | 说明 |
|---|---|---|
| 应用 | http://127.0.0.1:8080 | 控制台与开放 API |
| Prometheus | http://127.0.0.1:9090 | 目标、规则、`/alerts` 告警状态 |
| Grafana | http://127.0.0.1:3000 | 总览面板，匿名只读 |

默认 `docker compose up -d` 不带 `--profile observability`，只起数据库与应用；PostgreSQL、
Prometheus、Grafana 三个辅助服务端口只绑 `127.0.0.1`，不对局域网暴露，应用服务仍按 Compose
对外发布以支持演示与压测（见[安全审计](security-audit.md)）。

Grafana 管理员密码取 `GRAFANA_ADMIN_PASSWORD`，未设置时为 `admin`，仅限本地。面板与数据源由
`deploy/observability/grafana/provisioning/` 自动装载，容器重建后仍在。

应用配置了 `YICHEN_ACTUATOR_API_KEY` 时，Prometheus 抓取需要同一个值：Prometheus 不支持自定义
请求头，`prometheus.yml` 用 `basic_auth` 把密钥放在密码位（用户名忽略），后端同时接受
`X-Actuator-Key` 与这种 Basic 认证。

## 指标字典

抓取间隔 15 秒。计数器带 `_total` 后缀，Gauge 为瞬时值。

### 支付与退款

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_payments_total{result="created"}` | Counter | 支付单创建次数 |
| `yichen_payments_total{result="succeeded"}` | Counter | 支付成功次数 |
| `yichen_payments_total{result="failed"}` | Counter | 支付失败次数 |
| `yichen_payments_total{result="closed"}` | Counter | 支付单关闭次数（ADR 0083） |
| `yichen_payments_late_callbacks_total` | Counter | 支付单关闭后仍收到成功通知的次数（ADR 0083）；非零表示有资金到了已关闭的单 |
| `yichen_refunds_total{result="succeeded"}` | Counter | 退款成功次数 |
| `yichen_refunds_total{result="failed"}` | Counter | 退款失败次数 |
| `yichen_refund_processing` | Gauge | `PROCESSING` 状态退款单数量 |
| `yichen_refund_processing_oldest_seconds` | Gauge | 最老 `PROCESSING` 退款单已等待秒数 |
| `yichen_refund_processing_unreviewed` | Gauge | 其中还没人工结案的退款单数（ADR 0119） |
| `yichen_refund_processing_unreviewed_oldest_seconds` | Gauge | 其中还没人工结案的最老等待秒数；卡单告警读这个 |
| `yichen_refund_manual_replay_total{outcome}` | Counter | 控制台手动重放退款的次数，按结论分桶（ADR 0117） |
| `yichen_ledger_posting_skipped_total{reason}` | Counter | 自动记账被跳过的次数，按原因分桶；目前只有 `manual_entry`（账上已有生效的人工补账，ADR 0126） |

`PROCESSING` 超过 `yichen.refund.processing-timeout-seconds`（默认 60 秒）视为卡单，后台补偿任务
会重放渠道调用；Gauge 用于确认补偿是否真的在推进，而不是只看日志。
`manual_replay` 的 `outcome` 若长期以 `STILL_PROCESSING` 为主，说明渠道本身不稳或超时设置偏短，
该去查渠道与 `processing-timeout-seconds`，而不是继续催按钮。

### 渠道

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_channel_errors_total{provider,retryable}` | Counter | 渠道调用异常次数，按渠道与是否可重试 |

正常情况只应在故障注入或渠道维护时增长。`retryable="true"` 增长说明路由已尝试降级；
`retryable="false"` 增长通常是参数或凭据问题，需要看服务端日志里的渠道错误体。

### Outbox 与 Webhook

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_outbox_events{status="PENDING|SENDING|SENT|DEAD"}` | Gauge | 各状态事件数量 |
| `yichen_outbox_oldest_pending_seconds` | Gauge | 最老 `PENDING` 事件已等待秒数 |
| `yichen_webhook_enabled` | Gauge | 1 表示 Webhook 投递启用；关闭时 Outbox 积压属预期 |
| `yichen_webhook_backlog_alerting` | Gauge | 1 表示积压告警条件成立 |
| `yichen_webhook_backlog_alerts_total` | Counter | 积压告警状态切换次数 |

`SENDING` 长期不为 0 说明投递进程可能反复崩溃或超时回收阈值过大（`sending-timeout-seconds`，默认 300 秒）。

### 对账

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_reconciliation_tickets{status="OPEN|RESOLVED"}` | Gauge | 差错工单数量 |
| `yichen_reconciliation_tickets_oldest_open_seconds` | Gauge | 最老 `OPEN` 工单已存在秒数 |

对账批次本身用控制台查看；指标只回答「有没有人欠处理」。

### 账本一致性

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_ledger_integrity_enabled` | Gauge | 1 表示后台巡检启用；0 表示只有手动接口可用 |
| `yichen_ledger_integrity_scanned` | Gauge | 最近一次巡检扫描的单据数（支付 + 退款） |
| `yichen_ledger_integrity_findings` | Gauge | 最近一次巡检的差异总数 |
| `yichen_ledger_integrity_alerting` | Gauge | 1 表示差异数达到阈值 |
| `yichen_ledger_integrity_runs_total` | Counter | 巡检执行次数 |
| `yichen_ledger_integrity_findings_detected_total{issue}` | Counter | 累计发现的差异数，按 `MISSING_ENTRY` / `UNBALANCED_ENTRY` / `AMOUNT_MISMATCH` / `ORPHAN_ENTRY` / `SETTLED_WITH_DIFFS` 区分 |
| `yichen_ledger_integrity_alerts_total` | Counter | 进入告警的次数 |

**`findings` 必须与 `scanned` 一起看**：`scanned=0` 时 `findings=0` 不代表账本干净，只代表没扫到东西。
巡检是双向的：前三条差异从单据查凭证（钱收了有没有记账），`ORPHAN_ENTRY` 反过来从凭证查单据
（钱记了有没有单据）——业务单被误删时只有这一类会报出来（ADR 0089）。
巡检默认关闭（`yichen.ledger.integrity.enabled=false`），cron 每天 04:40，单次只扫最近
`scan-limit`（默认 200、上限 1000）条成功单据——更老的差异属于历史数据核查，不在每日任务范围内。
三个键都在 `application.yml` 的 `yichen.ledger.integrity` 段（`enabled` / `scan-limit` /
`alert-threshold`），分别可用 `YICHEN_LEDGER_INTEGRITY_ENABLED` / `_SCAN_LIMIT` / `_ALERT_THRESHOLD` 覆盖（ADR 0153）。
巡检只发现不处置：不补账、不开工单、不改单据状态，处置走控制台 `/billing/ledger-integrity`（ADR 0063、0088）。

**结算链也在这套巡检里**：`JE-SETTLE-<批次号>` 凭证与批次净额逐笔比对（ADR 0094），覆盖面只算净额大于 0 的
已出账批次——零额批次按设计不产生凭证，`DRAFT`/`CONFIRMED` 还没动钱，两者都不进扫描。所以
`checkedSettlements` 小于「出账过的批次数」是正常的，差的就是零额批次。

**冲红之后两条凭证都要对得上**（ADR 0095）：`REVERSED` 批次仍在结算链覆盖面内（原 `JE-SETTLE-` 凭证还在
账上，只是多了一张反方向的），另有一段单独比对 `JE-UNSETTLE-<批次号>` 反向凭证的借方合计与批次净额。
孤儿扫描也多认一个前缀：`JE-UNSETTLE-` 剥出批次号后必须能匹配到某个批次的 `reversal_entry_no`，
否则同样是 `ORPHAN_ENTRY`。净额为零的 `REVERSED` 批次没有反向凭证，不进反向扫描。

**已出账的批次事后还得再核一次**（ADR 0098）：出账闸门（ADR 0097）只管按下按钮那一刻，日终对账补跑、
渠道流水晚到、闸门被降级成告警时出的账，钱已经在商户手里，事后没有别的地方会提。巡检因此多一类
`SETTLED_WITH_DIFFS`：「这批已经出账，但它覆盖的期间里还有没闭合的对账差异」。判定口径与闸门一字不差
（同商户、同币种、`biz_date ∈ [periodStart, periodEnd)`、只数 `OPEN`），差异条数按需现算、不落库，
所以关掉工单之后下一轮巡检它自己就消失了。差异内容写在 `detail`（如
`2 条未闭合差异（AMOUNT_MISMATCH,LOCAL_ONLY）`），金额两列仍是正常的「应记 / 实记」，两列相等不是漏报。
两个边界：只报 `SETTLED`——`REVERSED` 的钱已经冲回，再报就是永远消不掉的噪音；`DRAFT`/`CONFIRMED`
按闸门的设计不拦，也就不在事后名单里。处置动作与金额类差异不同：金额类是「账记错了」要补账，
这一类是「钱付了、数没核干净」要回去把差异工单关掉或追渠道退款。

**窗口外的老数据靠试算平衡兜底**：同一页面的「全账试算平衡」区块调
`GET /api/console/billing/ledger-trial-balance`，全表聚合校验「每个币种的借方合计 = 贷方合计」，
并列出全表借贷不等的凭证，不受上面 `scan-limit` 窗口限制（ADR 0090）。它不产生指标、不进告警，
属于按需查询——每天跑一次全表聚合与 OLTP 抢 IO 不划算。明细里的科目净额就是余额：
`1101 渠道应收` 借减贷为应收未结算、`2201 商户待结算` 贷减借为应付商户，两者互为相反数属正常；
跨币种不折算，逐币种各自平衡。

**商户视角看同一笔数**：`GET /api/console/billing/merchant-balances` 把同一批凭证按商户归集
（商户由凭证号反查业务单：`JE-PAY-` → 支付单，`JE-REFUND-` → 退款单 → 原支付单），一行给累计收款、
累计退款、待结算净额与凭证数，按净额绝对值倒序（ADR 0091）。它解决的是「这 12 万欠的是谁、欠多少」——
巡检页的差异行也会就地显示该商户的待结算净额，排优先级不用跳页。**各行净额之和可以小于全表 2201 净额**：
业务单被删的孤儿凭证归不了商户，差额正好是孤儿，由巡检的 `ORPHAN_ENTRY` 单独报出，两个数字对不上不是 bug。

**结算批次**：`GET /api/console/settlements`（列表，按 `tenantScope` 切片）与
`POST /api/console/settlements`（生成，仅平台管理员）把「商户待结算净额」单据化（ADR 0092）。
生成按业务日半开区间取 `2201` 凭证，逐笔落 `settlement_item`。**本步骤不动钱**：不写凭证、不改 2201 余额，
打款与出账留给 M62-2。三条运营口径：

- 区间内已有凭证被别的生效批次占用时**拒绝**（409 并列出凭证号），不会静默跳过——跳过会让批次金额小于
  商户预期，而运营看到的是一个成功响应；`settlement_item(entry_no) WHERE released_at IS NULL` 的部分唯一
  索引是最后一道防线（并发下先查后写挡不住）
- 作废是状态、不删明细（原因必填，记审计），但会**释放**占用的凭证（`released_at`），同一区间可以重新生成；
  作废批次不占「同商户同币种同区间唯一」的位，否则区间选错就再也修不回来
- 净额 `paid - refunded` 由服务端算，**可以为负**：退款按凭证发生时间归期，本期退款可能对应上期收的钱。
  禁止负额会逼运营造「凑单」

**结算出账**：`POST /api/console/settlements/{batchId}/settle`（仅平台管理员）把 `CONFIRMED` 批次置为
`SETTLED`，写一张 `JE-SETTLE-<批次号>` 凭证（借 `2201` 商户待结算 / 贷 `1101` 渠道应收），并登记
`settled_at`（ADR 0093）。**不调用渠道打款**——钱由运营线下划出，回到控制台登记。四条运营口径：

- **先转账、后点出账**：系统只负责记账，不知道银行是否到账；出账金额固定取批次净额，请求体为空，
  运营不能在出账时改数（要改就作废重生成批次）
- **负净额不出账**（409）：本期退款多于收款说明商户倒欠平台，批次留在 `CONFIRMED` 等人工处理
  （下期冲抵或线下追款），不能把它「付出去」
- **净额为零可以出账但不产生凭证**：`settled_at` 有值、`journal_entry_no` 为空，表示这批数结清了但没钱动
- **`SETTLED` 只能走向冲红**：钱已划走，不能再作废；出问题走冲红（下一小节）。出账后商户净额投影按
  `收款 - 退款 - 已出账` 计（多出的 `settledMinor` 就是已付掉的部分），冲红会把这份扣减抵回去

**结算冲红**：`POST /api/console/settlements/{batchId}/reverse`（仅平台管理员）把 `SETTLED` 批次置为
`REVERSED`，另写一张 `JE-UNSETTLE-<批次号>` 反向凭证（借 `1101` 渠道应收 / 贷 `2201` 商户待结算），
金额固定取批次净额（ADR 0095）。**这是出账之后唯一的纠错路径**——账本不改历史分录，改数只能反向抵消。
四条运营口径：

- **冲红原因必填**（1–200 字，记审计 `SETTLEMENT_REVERSE` 并展示在批次详情）：冲红是把已经划走的钱在账上收回，
  事后必须能解释为什么
- **金额不给、也不能改**：反向凭证固定冲批次净额，冲掉多少必须等于当初付了多少；要冲一个不同的数，
  那是重新出账，不是冲红
- **冲完就能重新生成**：冲红释放明细占用的凭证（`released_at`），且「同商户同币种同区间唯一」不再把这批算在内，
  同一区间可以重新生成批次、再走确认 → 出账。这是修数的正路：冲掉错的、重出对的
- **零净额批次冲红不产凭证**：本来出账时就没有凭证，冲红只转状态；`REVERSED` 也是终态，一张凭证只能冲一次

冲红之后商户净额投影回到冲红前的数（`settledMinor` 靠「结算类凭证借方合计 - 贷方合计」自然相抵，
一个表达式同时吃掉出账与冲红），待结算余额重新欠在商户名下。

**结算对账单**：`POST /api/console/settlements/{batchId}/statements` 生成快照，
`GET /api/console/settlements/{batchId}/statements` 看历史，`GET /api/console/statements/{statementId}` 看详情，
`GET /api/console/statements/{statementId}/export.csv` 下载（ADR 0096）。四条运营口径：

- **对账单是快照，不是视图**：生成时把批次头（金额、当时的状态、结算/冲红凭证号）与逐笔明细整份复制下来，
  之后批次被冲红、同区间重新生成，都不会改动它。商户手里那份数必须一直对得上，否则核对变成追着数据跑
- **只有认过的批次能出**：`CONFIRMED` / `SETTLED` / `REVERSED` 可以；`DRAFT`（金额还会变）与 `VOID`（已作废）409。
  允许 `CONFIRMED` 是刻意的——商户常常先要对账单看一眼再确认
- **一个批次可以补发多份**：每份独立快照，旧的仍然存在（审计价值），不提供作废
- **CSV 一行一条明细**：元信息（对账单号、批次、商户、币种、期间、批次状态）逐行冗余，任何一行都能独立解释自己；
  金额是最小货币单位的正数，方向由「明细类型」表达；带 BOM，Excel 打开中文不乱码
- **谁能出**：登录即可，按 `tenantScope` 切片，越权与不存在统一 404（对账单是商户自己的账，不动钱，
  不需要出账那一档权限）；生成写审计 `SETTLEMENT_STATEMENT`

**出账前的对账差异闸门**（ADR 0097）：`POST /api/console/settlements/{batchId}/settle` 在动钱之前先看一眼
同商户、同币种、同业务日区间内还有多少张 `OPEN` 差异工单：

- **只拦出账**：生成只是把凭证圈起来、确认是商户自助，都不动钱；出账是唯一对应线下真实划款的动作，
  也是唯一值得为「数没核干净」付一次拒绝成本的地方
- **口径按批次自己**：`recon_item.merchant_id` = 批次商户、币种相同（明细没记币种的也算）、
  `recon_batch.biz_date ∈ [periodStart, periodEnd)`——看的日子和批次算的日子完全一致
- **`RESOLVED` 不拦**：那是人工判断过「这笔差异已解释清楚」，再拦就是重复劳动
- **默认硬拦，可降级告警**：`yichen.settlement.require-clean-reconciliation`（默认 `true`）为真时 409，
  报文带条数与差异类型；配成 `false` 只记 WARN 日志并放行——渠道侧长期挂账这类差异可能永远关不掉，
  硬编码成「永不放行」会把人逼去改库。放行决定只能靠审计 `SETTLEMENT_SETTLE` 事后对齐
- **详情先给结论**：批次详情的 `blockers`（`openDiffTickets` / `diffTypes` / `enforced`）在控制台抽屉里
  直接变成一条红字提示，不让运营按了按钮才看到 409
- **管不到事后**：已出账之后才冒出来的差异由巡检负责，不是这道闸门的职责

**结算月报**：`GET /api/console/settlements/monthly?month=YYYY-MM&merchantId=&limit=` 把跨批次的资金流按月汇总，
`GET /api/console/settlements/monthly/export.csv` 同参数下载（ADR 0099）。商户月底问的那句话——「这个月总共
结了多少、含哪几批、有没有退回来的」——以前只能一批一批下 CSV 手工加：

- **查询不是凭证**：批次事后被冲红，历史月份的数字会跟着变（钱确实退回去了）。月报回答「现在看是什么样」，
  要冻结某个月的定稿走对账单快照；真要锁死得做结账锁月，本组件不做
- **按资金发生时间归月**：出账计 `settled_at` 所在的月，冲红计 `reversed_at` 所在的月，净额 = 出账 - 冲红。
  跨月冲红会让同一批次出现两次（出账月一次、冲红月一次，方向相反），事件表里两行都在，点批次号能进详情追凭证
- **净额为 0 的批次不进月报**：它本来也不产生凭证（ADR 0094 口径），列进来只会让人以为漏账
- **月份边界跟对账同一个时区**：取 `yichen.reconciliation.zone`（默认 `Asia/Shanghai`）的当月 1 日 00:00 起算，
  用 UTC 会让上海 00:00–08:00 出账的批次掉到上个月
- **币种各自汇总不折算**：同一月份下 CNY 与 USD 各一个桶，不给合计——汇率口径一变，历史月报就不可复现
- **CSV 与对账单同规矩**：一行一条事件（出账或冲红），元信息逐行冗余，金额是最小货币单位，带 BOM
- **谁能看**：登录即可，按 `tenantScope` 切片，商户用户只看自己；管理员可传 `merchantId` 收窄，
  传了不存在的商户 404；只读不写审计

**月度对账单**：`POST /api/console/settlements/monthly/statements` 把某月某币种的口径冻结成一张发给商户的
定稿，`GET /api/console/settlements/monthly/statements` 看历史，`GET /api/console/month-statements/{id}`
与 `GET /api/console/month-statements/{id}/export.csv` 取详情与 CSV（ADR 0100）。月报是查询，月底发出去的
单据不能变，所以这里落快照——与批次对账单（ADR 0096）同一条思路，粒度从「一批」扩到「一个月」：

- **只增不改**：`settlement_month_statement` + 明细两张表，生成后没有任何改/删入口；批次事后被冲红，
  已发出的那份保持原样，数字变了再补发新的一份
- **口径复用月报**：归月、净额、只统计净额大于 0、月份边界取 `yichen.reconciliation.zone`——全部走
  `SettlementMonthlyQuery` 同一段 SQL，月报与对账单不会各算一套
- **幂等靠事件指纹**：指纹 =（事件数, 出账合计, 冲红合计）。同月同币种内容没变时重复生成返回既有那一份，
  运营连点两次不会发出两张一样的单；只想改备注、不想发新单的场景不存在，改了就说明数变了
- **没有资金流的月份直接拒绝**（409）：不出全零空单——一张全是 0 的对账单发给商户只会引来「是不是漏了」的追问
- **月份必填**：`month=YYYY-MM`，不默认当前月。对账单是对某个已结束月份的定稿，猜月份容易发错
- **谁能用**：登录即可并写审计 `SETTLEMENT_MONTH_STATEMENT`；商户用户归属取登录态（请求体里的
  `merchantId` 被忽略），管理员必须显式传，越权与不存在统一 404
- **不做结账锁月**：生成对账单不阻止后续冲红或补跑对账，只保证「已发出的那份不变」

**批量出单**：`POST /api/console/settlements/monthly/statements/batch` 一次把这个月该发的单都发出去
（ADR 0101）。月末几十家商户一户一币点几十次，漏一家、重复点都难发现：

- **不传 `merchantIds` 就是全量**：枚举该月该币种有资金流的全部商户，用的是月报同一段归月 SQL，
  所以「月报里出现的商户」和「批量会出单的商户」永远是同一批
- **只编排不重算**：逐户调用的就是「生成对账单」那个内核，指纹幂等、空月拒绝的语义完全一致；
  同一批连跑两次，第二次全部 `REUSED`，不会多出第二份
- **逐户四态**：`CREATED` 新建、`REUSED` 内容未变返回既有单据、`SKIPPED` 该月没资金流（不是错误）、
  `FAILED` 单户异常。整批不因某一家失败而失败——月末能出的先出，剩下的按逐户结论补
- **显式列表里有不存在的商户就整体 404**：写错商户号要立刻知道，不能静默只出一半
- **每户一个事务**：生成内核抽成独立 bean（`SettlementMonthStatementGenerator`），单户失败只回滚那一户
- **只给平台管理员**：批量一定跨商户，商户用户自己那份走单份生成；上限 500 户，`limit` 越界 400
- **不落批次表**：结果只在响应里，审计记一条 `SETTLEMENT_MONTH_STATEMENT_BATCH`，targetId 为 `月份/币种`，
  detail 写五个计数

**打包下载**：`GET /api/console/settlements/monthly/statements/export.zip?month=&currency=[&merchantId=]`
一次把这批单取走（ADR 0102）。能批量出单了，取件还在一份份点「下载 CSV」，月末发件仍在手工比对：

- **包内结构**：`index.csv`（单据号,商户号,月份,币种,净额(分),事件数,生成时间,文件名）打头，
  后跟每单一个 `<单据号>_<商户号>.csv`；单份 CSV 与「下载 CSV」同一段序列化，逐字节一致，不存在两套格式
- **每商户只打最新一份**：同月同币种可能有多份历史（冲红后补发），包里出现同一商户同期的两个数字就是事故；
  要看历史版本回列表逐份下钻
- **币种必填、不混币**：索引里的金额没有币种前缀，混币的包算不了合计；两种币种就下两个包
- **空集 404 / 达到 200 份 400**：不给空包（会让人以为成功），也不要一次几百份（说明筛选条件没给对）
- **商户用户同样能用**：包按登录商户切片，传别人的 `merchantId` 无效
- **只读但记审计**：`SETTLEMENT_MONTH_STATEMENT_EXPORT`，targetId `月份/币种`，detail 写份数与范围；
  单份 CSV 下载仍不审计
- **同步组装、不落盘**：百 KB 量级的包直接在请求内生成，不引入批次表与异步任务——包随时可以重来

**出单覆盖**：`GET /api/console/settlements/monthly/statements/coverage?month=&currency=[&merchantId=]&limit=200`
把「该出的」和「已出的」摆在同一张表（ADR 0103）。批量出单的逐户结论只活在那次响应里，第二天想确认
「这个月还有哪几家没出」只能拿月报清单和单据列表对眼睛：

- **口径完全复用**：应有单 = 月报同一段归月 SQL 枚举出的商户（`merchantIdsWithActivity`），
  已出单 = 月度对账单列表同一段查询；端点只做对齐，不判断金额、不重新归月
- **一行一商户、四态**：`MISSING`（有资金没单，月末最常见的事故）/ `MULTI_VERSION`（多份，冲红后补发，
  「这家这个月有两个数」必须被看见）/ `EXTRA`（当月没有净额大于 0 的批次却有单据）/ `COVERED`（正好一份）；
  排序 `MISSING → MULTI_VERSION → EXTRA → COVERED`，同类按商户号，第一屏就是待办
- **只给平台管理员**：天然跨商户，与批量出单同一道门，商户用户 403
- **空集 200、计数全 0**：与打包「空集 404」是刻意的差异——空表本身就是答案（这个月确实没事）
- **上限 200 户，超出标 `truncated`**：查看动作截断比 400 有用，但不假装完整
- **不落快照、不写审计**：覆盖是「此刻」的视图，存下来必然与单据列表不一致；打开一张表不改变任何状态
- 表里只有 `merchantId` 不给商户名（快照不存商户名，同 ADR 0096/0100），需要名字时对照商户列表
- **一眼看得见就点得动**（ADR 0104）：缺失行「补出单」直接调批量端点、只带这一户，回来报四个计数并重拉覆盖表；
  结论若是**跳过**就不是成功——批量口径说这户此刻没有可出账净额，与覆盖表的「缺失」打架，界面给 warning
  提示「口径不一致，先看月报」；有单的行「看版本」在对话框内就地展开该户该月该币种的全部单据（再点收起），
  不跳页、不动月报筛选器。覆盖表不给冲红/作废：它是「还差谁」的视图，不是单据处置台

**单据漂移自检**：`GET /api/console/month-statements/{statementId}/drift`（ADR 0105）
月度对账单是出单那一刻的快照，月报是「此刻」的查询——批次事后冲红、补退款，两者必然分叉。这是快照的
意义（事后不能改已发出的东西），但原先任何页面都无法回答「这份单和现在的月报差在哪」，只能拿两张表眼对：

- **只读、不修正**：端点算出当期同口径的现值、与快照逐项比较，**不回写快照、不写审计**；要不要重出单
  是运营的决定，不是自检的动作
- **三态**：`MATCH`（五项全等，返回空差异清单）/ `DRIFT`（当期仍有该币种事件但数字变了，逐项列出
  `stored` 与 `current`）/ `GONE`（当期该商户该月该币种已无任何事件，`current` 为 `null`——整批被冲光或删净）
- **比六项、只列不一致的**：`settledCount` / `settledMinor` / `reversedCount` / `reversedMinor` /
  `netMinor` / `eventCount`；相等项不出现，读的人不必自己找哪一格变了
- **重算复用月报同一段逻辑**：以快照里的 `monthStart` / `monthEndExclusive` 为区间（不从 `month` 重推，
  避免月长/时区配置变更后算出相邻区间）、时区取当前 `yichen.reconciliation.zone`，调月报 `report(...)`
  取同币种那一桶；`eventCount = settledCount + reversedCount`
- **权限与单份详情一致**：商户只看本商户，越权与单据不存在统一 404；挂 `/api/console/month-statements/`
  子资源下，与列表/详情/CSV 同一道门（`authenticated`），不需要额外的 admin 白名单
- **月份与币种以快照为准**：不进请求参数——问的是「这份单」，不是「这个月」

**自检怎么看**（ADR 0106）：月报抽屉里每份月度对账单的操作列有「自检」，点开是「口径自检」对话框——
一次一份，打开即查、关闭即清（自检的语义就是「此刻」，缓存十分钟前的结论只会误导解释）：

- `MATCH` 只给一条成功提示「这份单与当期月报一致」，**不渲染差异表**——同等的数字并排摆两遍没有信息量
- `DRIFT` 给一条警示 + 差异表（`项目` / `单据` / `当期`），只列不一致的那几项；金额按该单币种格式化，
  笔数出整数；**不画方向箭头、不判对错**——数字涨落都可能合理，方向感会让人自己编因果
- `GONE` 给红色警示：当月该商户该币种已无任何事件，单据本身仍然有效，不需要处理
- 对话框不放任何写按钮：要不要补发新单取决于商户是否已收到旧单、是否跨月，这些只有人知道；
  处置走月报里的重新生成（幂等、只增不改）
- 一次一份、不做「全部自检」：每份单都要重算一段归月聚合，几十份就是几十次全表扫描；
  批量体检更适合做成定时任务把 `DRIFT`/`GONE` 计数落成指标，那是后续形态

**整月体检怎么看**（ADR 0107）：`GET /api/console/settlements/monthly/statements/drift-scan?month=&currency=[&merchantId=]&limit=`
（仅平台管理员）一次回答「这个月已出的单里，有几份和当期月报对不上」：

- 返回四个计数 `scanned` / `matched` / `drifted` / `gone`，`rows` **只放异常的行**——一致的不逐条列出
- 行内 `status` 与单份自检同构：`GONE` 排在 `DRIFT` 前面（整批没了比数字变了更急），同类按商户与单号排序
- 只回答「已经出了的单」对不对；「该出没出」看月报里的**出单覆盖**，两者互补
- 同一商户同一月的多版本单共享一次重算，所以旧版会显示 `DRIFT`、补发的那版通常是 `MATCH`
- `limit` 默认 200、上限 200，扫到上限 `truncated=true` 而不是报错；只读，不写审计、不改快照、不自动补发
- 不做定时任务：多久跑一次、`DRIFT` 要不要告警、指标按商户还是按币种切分，都还没有答案

界面上在月报抽屉的按钮条里，`出单覆盖` 旁边就是**漂移体检**（ADR 0108，仅平台管理员），
沿用月报已经选好的月份与币种：

- 顶部四块数字：`扫描单据` / `一致` / `漂移` / `已消失`，正文只列异常的行——四十行「一致」会把要处理的两行挤出屏幕
- `已消失` 是红的、`漂移` 是橙的，与列表顺序同一套优先级
- 「差异」列报前三个字段名再加总数（`冲红笔数、冲红金额、净额 等 4 项`），够判断变化类型
- 要看某一单到底差哪几项，点那一行的 `自检`：体检对话框先关、自检对话框再开，不叠两层遮罩；
  要接着看下一份就重新点 `漂移体检`，只读、无副作用，重扫就是一次归月聚合
- 数字变了的行可以就地 `补发`（ADR 0110）：按当期口径**追加一份新的**月度对账单，商户号、月份、
  币种直接取自该行；旧单保持原样（不改不删），之前发给商户的那份要不要撤回得人自己决定，
  所以会先弹一次确认
- 补发走的是同一个单户生成端点，所以「内容没变」时它返回的还是原来那份——这时界面只提示
  「先重新体检」，**不会谎报补发成功**；补发完体检与单据列表各重拉一次，不拿旧行改状态
- `已消失` 的行没有补发按钮：那个商户那个月那个币种已经没有资金流，单户生成会被直接拒掉；
  单据本身仍然有效，不需要动作
- 同一个月补发过几次之后，月报的历史表里同一个商户会出现两三行——「版本」列直接标出
  `v2 最新` / `v1 旧版`（ADR 0111）；只有一份的组显示 `-`，不拿 `v1 最新` 占满屏幕。
  版本是算出来的（同商户 + 同月 + 同币种按生成时间排序），不是存在表里的：补发一次自动多一版
- `旧版` 不等于失效：它仍是当时发给商户的那份有效凭证，只是不再代表当前口径；要不要撤回、
  要不要补发新的，只有人知道
- 顶部出现「只扫了前 200 份」时，说明还有没扫到的，可以按月报的商户号收窄后再扫；
  **没列出来不等于没问题**

### 订阅计费

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_billing_advanced_total` | Counter | 推进到下一账期的订阅数 |
| `yichen_billing_invoices_issued_total` | Counter | 计费任务自动开出的账单数 |
| `yichen_billing_canceled_total` | Counter | 到期取消生效的订阅数 |
| `yichen_billing_skipped_total` | Counter | 并发冲突跳过的订阅数 |
| `yichen_billing_failures_total` | Counter | 处理失败的订阅数 |
| `yichen_billing_overdue_total` | Counter | 因账单逾期转入 `PAST_DUE` 的订阅数 |
| `yichen_billing_overdue_failures_total` | Counter | 逾期任务处理失败的账单数 |
| `yichen_billing_charge_succeeded_total` | Counter | 自动扣款成功的账单数 |
| `yichen_billing_charge_failed_total` | Counter | 自动扣款被拒的账单数 |
| `yichen_billing_charge_pending_total` | Counter | 渠道结果未知、留待对账的扣款数 |
| `yichen_billing_charge_skipped_total` | Counter | 本轮跳过扣款的账单数 |
| `yichen_billing_charge_exhausted_total` | Counter | 重试阶梯耗尽转 `PAST_DUE` 的订阅数 |
| `yichen_billing_charge_failures_total` | Counter | 扣款任务处理异常的账单数 |
| `yichen_billing_charge_manual_retry_total` | Counter | 控制台手动重扣次数 |
| `yichen_billing_charge_unknown_succeeded_total` | Counter | 结果未知单重放后确认成功的笔数 |
| `yichen_billing_charge_unknown_failed_total` | Counter | 结果未知单重放后确认被拒的笔数 |
| `yichen_billing_charge_unknown_unresolvable_total` | Counter | 缺支付方式引用、无法重放的未知单笔数 |
| `yichen_billing_charge_unknown_failures_total` | Counter | 收口任务处理异常的未知单笔数 |
| `yichen_billing_charge_unknown_parked` | Gauge | 超出重放窗口、只能人工处理的悬置单数（客观量） |
| `yichen_billing_charge_unknown_unreviewed` | Gauge | 其中还没人工结案的单数；悬置告警读这个（ADR 0119） |
| `yichen_billing_charge_unknown_enabled` | Gauge | 扣款结果未知收口任务是否启用（1 启用）；关闭后 `parked` 停在上一轮的值，悬置告警靠它判断口径（ADR 0114） |
| `yichen_billing_trial_invoiced_total` | Counter | 试用到期时确保账单存在的次数 |
| `yichen_billing_trial_grace_total` | Counter | 试用到期无支付方式、仍在宽限期的订阅数 |
| `yichen_billing_trial_past_due_total` | Counter | 试用到期超过宽限期转入 `PAST_DUE` 的订阅数 |
| `yichen_billing_trial_skipped_total` | Counter | 试用到期任务的并发冲突数 |
| `yichen_billing_trial_failures_total` | Counter | 试用到期任务处理失败的订阅数 |
| `yichen_billing_trial_due` | Gauge | 试用已到期仍处 `TRIALING` 的订阅数 |
| `yichen_billing_past_due_scanned_total` | Counter | 逾期宽限收口扫描的订阅数（ADR 0039） |
| `yichen_billing_past_due_canceled_total` | Counter | 逾期超过宽限期被取消的订阅数 |
| `yichen_billing_past_due_skipped_total` | Counter | 逾期收口跳过的订阅数（只统计模式或并发冲突） |
| `yichen_billing_past_due_failures_total` | Counter | 逾期收口处理失败的订阅数 |
| `yichen_billing_past_due_due` | Gauge | 已过宽限期仍处于 `PAST_DUE` 的订阅数（每轮末尾重算） |

任务默认不开启（`yichen.billing.scheduler-enabled=false`）。开启后按 `yichen.billing.cron`
（默认 02:30，时区 `yichen.billing.zone` 默认 Asia/Shanghai）运行，单次最多处理
`batch-size × max-batches` 条。计数器长期为 0 且确实有到期订阅时，先确认调度开关与 cron 时区。
任务可重跑：`skipped` 只代表同一订阅被别的实例抢先处理，不需要人工介入。

逾期检查与计费任务共用 `yichen.billing.scheduler-enabled` 开关，独立 cron `yichen.billing.overdue-cron`
（默认 03:00）。它只扫描 `OPEN` 且 `due_at` 已过的账单，把对应 `ACTIVE` 订阅置 `PAST_DUE`；
账单状态不变、仍可收款。`overdue` 长期为 0 但确实存在逾期账单时，先确认开关与 cron；
`overdue.failures` 增长说明账单数据异常（如订阅缺失），按 WARN 日志里的 `invoiceId` 排查。

自动扣款（M31-2）与上面两个任务共用 `yichen.billing.scheduler-enabled`，独立 cron
`yichen.billing.charge-cron`（默认每小时第 5 分钟）。参数：`yichen.billing.charge.lead-seconds`
（提前扣款秒数，默认 86400）、`charge.batch-size`（单次扫描账单数，默认 100）、
`charge.retry-delays-days`（失败重试间隔，默认 `1,3,5,7`，长度即重试次数）。

排障要点：

- `charge.skipped` 高但 `succeeded` / `failed` 都为 0：多是没有有效支付方式、订阅已取消、
  账单已有在途单，或渠道不支持免密扣款（WARN 日志带 `invoiceId` / `provider`）
- `charge.pending` 增长代表渠道结果未知，支付单停在 `PAYING`。这类单由结果未知收口任务
  （M32-1）在安静 10 分钟后用**原幂等键**重放渠道确认结果，不会换键重扣
- `charge.exhausted` 表示阶梯走完仍未收到款，订阅已转 `PAST_DUE`，账单仍 `OPEN`
  等人工处理；此时再调度不会继续扣款
- 阶梯耗尽或结果未知时，可在控制台「扣款尝试」页按账单查失败原因，改绑有效支付方式后手动重扣；
  `charge.manual_retry` 只统计手动动作，失败仍按 `charge.failed` 计入

试用到期任务（M42-1，ADR 0050）同样共用 `yichen.billing.scheduler-enabled`，独立 cron
`yichen.billing.trial-expiry-cron`（默认每小时第 15 分钟）。它扫 `TRIALING` 且 `trial_end` 已过的订阅，
确保当前账期有账单：有支付方式的把 `due_at` 设成当前时刻交给扣款任务；没有支付方式的在
`yichen.billing.trial-grace-days`（默认 14，`<= 0` 表示只出账不转逾期）内保持 `TRIALING`，超期转
`PAST_DUE`。`trial.due` 长期不降说明任务没跑或有订阅一直出不了账，按 WARN 日志里的
`subscriptionId` 排查；重复执行不会重复出账。

结果未知收口任务（M32-1，ADR 0035）与其它计费任务共用 `yichen.billing.scheduler-enabled`，
独立 cron `yichen.billing.charge-resolve-cron`（默认每 10 分钟）。参数：
`charge.resolve-after-seconds`（安静期，默认 600，短于渠道回调窗口的历史单才会被碰到）、
`charge.resolve-window-seconds`（重放上限，默认 86400，对应 Stripe 幂等键 24 小时有效期）、
`charge.resolve-batch-size`（单批处理数，默认 20）。

排障要点：

- `unknown.succeeded` 增长是正常收敛：支付单转 `SUCCEEDED`，账本、账单 `PAID`、订阅恢复一并回写
- `unknown.failures` 或单笔反复 `stillUnknown`：渠道持续不可用，单留在 `PAYING` 等下一轮，
  先看 `yichen.channel.errors` 与渠道侧状态
- `unknown.unresolvable`：渠道回查也拿不到结论（渠道不支持回查或返回非临时错误），需人工核对
- Gauge `unknown.parked` 大于 0 说明有单超出 24 小时、且渠道侧查不到记录，只能人工在渠道后台核对
- 超过 24 小时或缺支付方式的单不再重放，改走渠道只读回查（Stripe `metadata.orderNo` 反查
  PaymentIntent），既不重复扣款也不按金额猜；回查收敛的单不计入 `parked`

### 普通支付单悬置回查

与上面的「结果未知收口」互补但**不复用**同一个开关：独立 `yichen.payment.recover.enabled`
（默认 `false`）与独立 cron `yichen.payment.recover.cron`（默认每两小时第 20 分，时区与其他 cron 一样取
`yichen.schedule.zone`，ADR 0200）。参数：`recover.after-hours`（安静期，默认 24）、`recover.window-days`
（回查窗口，默认 7）、`recover.batch-size`（单批条数，默认 20）。

它只扫 `invoice_id IS NULL` 且 `status='PAYING'` 且 `provider` 非空的单，**只回查、绝不重放**——
普通支付的渠道创建没带幂等键，重放等于二次下单。因此这个任务的价值全在「webhook 丢了但钱已经收了」
这一类：渠道侧成功、本地永远 `PAYING`，账上没有这笔钱。

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_payments_recover_succeeded_total` | Counter | 回查渠道确认为成功的普通支付单数 |
| `yichen_payments_recover_failed_total` | Counter | 回查渠道确认为失败的普通支付单数 |
| `yichen_payments_recover_still_unknown_total` | Counter | 渠道侧仍无定论、保留 `PAYING` 的单数 |
| `yichen_payments_recover_failures_total` | Counter | 回查渠道抛异常的单数 |
| `yichen_payments_recover_parked` | Gauge | 超出回查窗口仍停在 `PAYING` 的普通支付单数（客观量） |
| `yichen_payments_recover_unreviewed` | Gauge | 其中还没人工结案的单数；悬置告警读这个（ADR 0119） |
| `yichen_payments_recover_enabled` | Gauge | 普通支付单回查任务是否启用（1 启用）；关闭后 `parked` 停在上一轮的值，悬置告警靠它判断口径（ADR 0114） |

排障要点：

- `recover.succeeded` 大于 0 就是 webhook 正在丢的信号：先查 `yichen.outbox.events{status="DEAD"}`、
  端点可达性与验签密钥是否轮换过，而不是把它当正常收敛
- `recover.failed` 收口的是用户在渠道侧放弃、意图过期的单，属于自动关单，不需要人工介入
- `recover.still_unknown` 反复涨而 `scanned` 不降：渠道回查接口不可用，或渠道不支持按订单号反查
  （`queryCharge` 默认返回空），此时该任务对此渠道实际无收益
- Gauge `recover.parked` 大于 0：超 7 天仍查无定论，只能人工在渠道后台核对。加大窗口只是把问题延后，
  不解决渠道侧根本没有记录这件事
- 这个任务**不改写 `updated_at`**，所以仍未知的单会在窗口内每轮被查一次；这是有意为之，
  touch 一次会让它永远停在下界附近反复入选

控制台入口（ADR 0113）：支付单页的「仅看悬置」开关走的是同一套判定（`GET /api/console/payments?stalled=true`），
筛选条件与任务候选查询**逐字一致**——两处任何一个条件不同，界面就会出现「说有 3 单、任务扫到 0 单」。
打开开关时顶部给出两个数：窗口内的等自动回查，超窗口的只能人工。

总览入口（ADR 0115）：运营总览首页的「悬置未收口」卡片把三条跑道摆在一起——支付悬置、扣款未知悬置、
退款卡单，各自只数「自动机制已经交不动」的那部分（前两类超窗口、退款超处理超时），三项数字各自可点进
同一口径的列表页。**每天只看一个页面**的场景下，这里是唯一保证被看见的位置；告警（ADR 0114）与它读的是
同一批判定条件，不会互相打脸。

扣款侧的手动回查（ADR 0116）：扣款尝试页对 `PAYING` 的行给「立即回查」，调
`POST /api/console/billing/charge-attempts/{paymentOrderId}/recover`，走的是与自动任务同一条只读回查用例
（`recoverUnknownCharge`），不动钱、不改账单在途名额。`outcome` 为 `SUCCEEDED` / `FAILED` 时账单与账本同事务补齐；
`STILL_UNKNOWN` 表示渠道仍无定论，单子保持 `PAYING`。没有这个入口之前，运营面对未知扣款单只有「重扣」可选，
而重扣在结果未知时是禁止的（会二次扣款），等于没有任何安全动作。

退款侧的手动重放（ADR 0117）：退款单页对 `PROCESSING` 的行给「立即重放」，调
`POST /api/console/refunds/{refundId}/replay`。它与 `RefundRecoveryScheduler` 走同一条执行路径（按原退款单号
构造 `RefundRequest` → 渠道 → `completeRefund`），区别只是不等 60 秒超时。**渠道按退款单号幂等，重放不会退
两次钱**，所以对商户开放；重复点击由 `doCompleteRefund` 的终态守卫收敛（第二次直接 `SKIPPED`，不多记账）。
`outcome=STILL_PROCESSING` 表示渠道仍无定论、单子继续留在处理中，**不要当失败处理**；只有 `FAILED` 才是渠道
明确拒绝、退款单已终态。

| 动作 | 端点 | 说明 |
|---|---|---|
| 摘要 | `GET /api/console/payments/stalled/summary` | `withinWindow` / `parked` 两个数，阈值随响应回带 |
| 手动回查 | `POST /api/console/payments/{id}/recover` | 只读查渠道，不动钱；写审计 `PAYMENT_RECOVER` |
| 扣款回查 | `POST /api/console/billing/charge-attempts/{paymentOrderId}/recover` | 只读查渠道，不动钱；写审计 `CHARGE_RECOVER`（ADR 0116） |
| 退款重放 | `POST /api/console/refunds/{refundId}/replay` | 按退款单号幂等重调渠道；写审计 `REFUND_REPLAY`（ADR 0117） |
| 人工结案 | `POST /api/console/payments/{id}/manual-review`、`POST /api/console/refunds/{id}/manual-review` | 只记「核过了」，**不改单据状态**；写审计 `MANUAL_REVIEW_MARK`（ADR 0119） |
| 撤销结案 | `POST /api/console/manual-reviews/{id}/revoke` | 留痕不删行，撤销后回到未结案口径；写审计 `MANUAL_REVIEW_REVOKE` |

手工回查的边界：

- 它调的是任务同一条用例，所以**不会**二次下单、不会换幂等键；查到成功就走正常回写，账本与出站事件同事务补齐
- 渠道仍无定论时返回 `STILL_UNKNOWN`、单据保持 `PAYING`——不要把「查不到」当失败处理，
  盲判失败会释放账单在途名额并引出二次扣款
- 超窗口的单仍然可以手动回查（渠道后台补录之后往往就能查到）；控制台刻意**不提供**「强制关单」，
  渠道可能已经收了钱，关单只会让钱与账彻底脱节
- 对商户开放（与关单同档，不动钱），越权与不存在统一 404；没有批量回查按钮，避免一次点光渠道查询配额

人工介入的效果回看（ADR 0118）：总览「悬置未收口」卡片底部多一行「近 24h 人工介入 支付 N 次 · 仍 M」，
三类动作各一段，统计来自审计表，窗口 `yichen.console.overview.manual-action-window-hours`（默认 24）。
读法就三句：**次数涨而单据数不涨** → 有人在反复点同一张，停下来去渠道后台；
**仍悬置数长期等于动过的单据数** → 这类单按钮救不了，只能人工核对渠道；**仍悬置数回落** → 动作有效。
它和上面的悬置数是两个口径（前者只数超阈值的，后者数动过且仍悬置的），不要相减。

悬置单的人工结案（ADR 0119）：M71–M76 把三类悬置做到了「可见 → 可动 → 可回看」，但 `stillStuck` 长期等于
`orders` 时运营没有出口——这类单往往**核对清楚了也仍然要留在原地**（钱在渠道、等对账）。所以 M77 补一个
「可收口」的记号：三张列表（支付、退款、扣款尝试）的行内「标记已核对」，写 `manual_review`，**单据状态一个字
不动**。为什么不动状态：支付单置失败会释放账单在途名额（ADR 0035 禁盲判失败），退款单置失败会释放支付单的退款
额度，这两件事都属于「解决」而不是「结案」，会把账面与渠道的事实差藏起来。结案只是「这笔人看过了」，
所以撤销零成本。

三个 Gauge 的口径因此分成两层：

- 客观量 `yichen_*_parked` / `yichen_refund_processing_oldest_seconds` 语义不变，**人工结案后不降**——
  钱与账的差异还在，面板与趋势要能看见它
- 动作量 `yichen_*_unreviewed` 只数还没结案的，**告警读这个**；结案后告警停，撤销后立刻回来

读法：「客观量不降、动作量下降」说明有人在真的收口；两个数都降说明单据本身走出去了；
客观量涨而动作量不涨说明新来的单还没人看。控制台不批量结案、也没有「结案台账页」——结案是逐单的决定，
批量只会把「没看」盖成「看过」。

告警联动（ADR 0114）：`YichenPaymentRecoverParked` 与扣款侧的 `YichenChargeUnknownParked` 都在
「超窗口悬置 > 0」且任务开关打开时响。两条规则都带 `enabled` 前置，因为关掉开关只停调度、
Gauge 会停在上一轮的值——不带这个条件就是一条永不熄灭的假告警。反过来也要记住：
**开关关闭时这两个数既不更新也不告警，悬置量完全不可见**，生产应显式打开。

### 等锁超时

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_lock_timeouts_total` | Counter | 等行锁超过上限而放弃的次数，标签 `zone` 与 `target`（ADR 0136） |

`zone` 三值：`api`（退款初次执行）、`console`（补账 / 红冲 / 手动重放）、`recovery`（退款定时补偿）；
`target` 三值：`payment` / `refund` / `unknown`（红冲只知道单号、类型未知时不猜）。组合固定 5 种，
基数不随单据数增长。

**频率才是信号**：偶发是正好撞上；`console` 持续增长是人重复点击或两个操作互占；`recovery` 持续增长
最危险——定时补偿每轮都撞上限，说明有事务长期持着那一行（忘了提交，或把渠道 HTTP 调用包进了事务），
卡单不会自己收敛。

窗口与聚合收敛在一条记录规则里（ADR 0138），告警与面板都读它，不再各写一个 `[5m]` / `[10m]`：

| 记录规则 | 表达式 | 说明 |
|---|---|---|
| `yichen:lock_timeouts:10m` | `sum by (zone) (increase(yichen_lock_timeouts_total[10m]))` | 按 `zone` 的 10 分钟增量 |
| `yichen:lock_timeouts:threshold` | `vector(20)` | 告警阈值，**改阈值只改这一行** |

告警判 `yichen:lock_timeouts:10m > scalar(yichen:lock_timeouts:threshold)`，面板就画这两条序列：
窗口、聚合、阈值都只有一个来源。**必须套 `scalar()`**——左侧带 `zone`、阈值无标签，直接比较会按标签
全等匹配得到空集（告警永远不响），写 `on()` 会丢 `zone` 标签，写 `ignoring(zone)` 会撞 many-to-one
（ADR 0139 有四种写法的实测对比）。

面板上色的 20 仍写在面板 JSON 的 `fieldConfig.thresholds` 里（Grafana 阈值不能引用查询结果），
它只决定曲线颜色，不决定是否告警。

规则本身有语义测试：`alerts_test.yml`（15 条短 for 规则）与 `alerts_test_long_for.yml`
（`for: 26h` 的巡检盲区规则，按小时评估）由 `promtool test rules` 执行。
`promtool check rules` 只校语法、拦不住窗口与阈值写错。本地跑法与 CI 一致：

```bash
docker run --rm -v "$PWD/deploy/observability:/rules:ro" \
  --entrypoint promtool prom/prometheus:v3.17.0 check rules /rules/alerts.yml
docker run --rm -v "$PWD/deploy/observability:/rules:ro" \
  --entrypoint promtool prom/prometheus:v3.17.0 test rules /rules/alerts_test.yml /rules/alerts_test_long_for.yml
```

改告警的 summary / description 必须同步改测试里的 `exp_annotations`（逐字比对，见 ADR 0139 限制 3）。

一条告警在仓库里有四处落点：规则、语义测试、本页的处置表、Grafana 面板引用。四处靠人工同步，漏改只有
人眼能发现（`promtool` 不会因为「新增告警没写测试」「删告警没改文档」失败），所以加了一个名字级覆盖自检：

```bash
python3 scripts/check_alert_coverage.py
```

它校验 `alerts.yml` 的每条 `alert` 都在测试文件里有 `alertname` 断言、都在本页告警处置表里有一行；
每条 `record` 都在记录规则表里有一行；面板里引用的 `yichen:` 序列都是真实存在的记录规则。反向也查——
测试 / 文档 / 面板里出现 `alerts.yml` 没有的名字同样报错（改名只改一半会被抓到）。脚本只管「有没有被
覆盖」，值与语义仍归 `promtool test rules`（ADR 0140）。

新增一条告警的完整改动顺序：`alerts.yml` 加规则 → 测试文件加 case（含 `exp_annotations`）→ 本页处置表
加一行 → 守住阈值就再加记录规则并在记录规则表登记 → 跑 `promtool check/test` 与上面的脚本 → 面板需要就加。

指标名本身也有校验：

```bash
python3 scripts/check_metric_names.py
```

PromQL 对不存在的指标不报错、只返回空集，所以指标在 Java 侧改名或删除后，告警会**静默不再触发**、
面板画空线，任何构建都不会失败。这个脚本扫源码里的 `Counter.builder(...)` / `Gauge.builder(...)`
注册点，把它当成指标字典，要求 `alerts.yml` 与面板 `expr` 里出现的每个 `yichen_*` 标识符都能溯源到
一个真实注册点（点号名转下划线、`_total` / `_created` / `_sum` / `_count` / `_bucket` 等类型后缀在
比对前剥掉，所以裸名与带后缀的写法都接受）。`promtool test rules` 用的是测试文件里伪造的序列，它
不知道生产代码注册了什么名字——**这层只有脚本能守**（ADR 0141）。

### 限流与审计

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_rate_limit_rejected_total` | Counter | 按来源 IP 限流拒绝次数 |
| `yichen_merchant_rate_limit_rejected_total` | Counter | 按商户配额拒绝次数 |
| `yichen_audit_purged_total` | Counter | 审计日志清理删除行数 |
| `yichen_audit_write_failed_total` | Counter | 审计落库失败次数：**每涨一次就有一条操作没有留痕**，由 `YichenAuditWriteFailures` 盯住（ADR 0172） |
| `yichen_audit_truncated_total` | Counter（label `column`） | 写入前被截断到列宽的字段数：超长说明上游传了超过列宽的值，审计还在但内容不全（ADR 0172） |

## 告警与处置

规则文件：`deploy/observability/alerts.yml`。本地无 Alertmanager，告警状态在 Prometheus
`/alerts` 与 Grafana 面板查看；生产可把同一份规则挂给 Alertmanager。

| 告警 | 触发条件 | 先做什么 |
|---|---|---|
| `YichenAppDown` | 抓取失败（持续 2 分钟） | `docker compose ps` 看容器状态；`/actuator/health` 是否 `UP`；再查启动日志与数据库连通性 |
| `YichenOutboxPendingStuck` | 最老 PENDING 超 900 秒（持续 5 分钟） | 看 `YICHEN_WEBHOOK_ENABLED` 是否关闭、端点是否可达、`yichen.webhook` 投递日志；关闭 Webhook 时积压属预期，应调大阈值或关闭该告警 |
| `YichenOutboxDeadBacklog` | DEAD 超过 50 条（持续 10 分钟） | 控制台投递页按 DEAD 过滤，修复对端后单条重试；确认是签名失败还是持续 5xx |
| `YichenWebhookBacklogAlerting` | `backlog.alerting=1`（持续 5 分钟） | 与应用日志里 `WebhookBacklogMonitor` 的 WARN 对照，确认是最老等待还是 DEAD 数量触发 |
| `YichenRefundProcessingStuck` | 最老 PROCESSING 超 300 秒（持续 10 分钟） | 查补偿任务是否在跑（`yichen.refund.recovery-interval-ms`）、渠道退款是否幂等、是否有行锁或长事务 |
| `YichenReconciliationTicketsOpen` | 最老 OPEN 工单超 24 小时（持续 10 分钟） | 控制台对账页确认差异类型；补录流水后重跑批次，或按工单结论关闭 |
| `YichenChannelErrors` | 10 分钟新增超 10 次 | 按 `provider` 定位渠道，看 Stripe 返回码与网络；确认降级是否生效 |
| `YichenRateLimitRejected` | 5 分钟拒绝超 50 次 | 区分真实攻击与阈值过低；代理后注意取到的是真实客户端 IP |
| `YichenMerchantQuotaRejected` | 5 分钟拒绝超 50 次 | 查是否某商户流量突增，或配额配置过低；平台全局密钥不受该限制 |
| `YichenLedgerIntegrityFindings` | 巡检启用且差异数 > 0（持续 30 分钟） | 打开 `/billing/ledger-integrity` 看单号与类型：`MISSING_ENTRY` 走补账，`AMOUNT_MISMATCH` 先查谁改了数。**不要直接改 `journal_entry` 抹平**——巡检比对的就是它 |
| `YichenLedgerIntegrityBlind` | 巡检启用且扫描数为 0（持续 26 小时） | `scanned=0` 不是健康信号。查 cron 是否被跳过、数据库是否可写、库里是否确实没有成功单据（新环境可静音） |
| `YichenPaymentRecoverParked` | 回查启用且超窗口悬置 > 0（持续 30 分钟） | 控制台支付单页打开「仅看悬置」，看「已超窗口」那几张：去渠道后台核对，查到结果用行内「立即回查」收口。这批单的钱可能已在渠道侧、账上没记 |
| `YichenChargeUnknownParked` | 计费调度启用且超窗口悬置 > 0（持续 30 分钟） | 控制台「扣款尝试」页按停滞原因定位：`NO_PAYMENT_METHOD` 去绑卡，`EXHAUSTED` 核对后人工重扣；`PAYING` 的行先用「立即回查」确认渠道到底扣没扣（ADR 0116）。幂等键已过期，不能再靠自动重放 |
| `YichenAuditWriteFailures` | 10 分钟内审计落库失败次数 > 0（持续 1 分钟） | 审计写入刻意 `catch` 异常（主流程已成功），所以失败只有一行 ERROR 日志。按日志里的 `action` 与 SQL 错误定位：`value too long` → 某个取值超过列宽（`check_audit_actions` 的 R7/R8 本该在 CI 拦住，查是否绕过脚本改了枚举或资源名）；连接/锁超时 → 数据库侧问题；表不存在 → schema 漂移。**这段时间的操作审计补不回来**，只能记运维台账（ADR 0172） |
| `YichenLockTimeouts` | `yichen:lock_timeouts:10m > scalar(yichen:lock_timeouts:threshold)`（阈值记录规则现为 20，持续 5 分钟） | 先看 `zone`：`console` 多是人工重复点击，提示到位即可；`api` 看是否多实例并发撞同一张单；`recovery` 要当故障处理——查 `pg_stat_activity` 里 `state='idle in transaction'` 的会话，确认是否有事务忘了提交或把渠道 HTTP 调用包进了事务（ADR 0136） |
| `YichenScheduledJobFailures` | 1 小时内该定时任务的失败次数 > 0（持续 1 分钟） | 看告警实例的 `task` 标签、以及面板「定时任务失败（1 小时增量）」，对照「定时任务的失败计数」一节的 task 表判断它负责的钱/账用途：`ledger-integrity` 是账本可能已经不平，`reconciliation` 是前一业务日没对账（差异数为 0 不代表没有差异），`billing-charge` / `charge-resolve` 是账单没扣 / 未知扣款没收口，`refund-recovery` 是退款卡单不再重放，`webhook-backlog` 是告警的检查器自己死了。再看应用日志里同名的 warn 与栈（数据库连不上、连接池耗尽、锁等待超时最常见），修好后等下一轮或从控制台对应入口补跑（ADR 0208） |

阈值是默认起点，不是契约。业务量变化后直接改 `alerts.yml`，不要为了「不告警」把阈值调到失效。

## 依赖与漏洞巡检

漏洞有两条发现通道，职责不同（ADR 0085）：

| 通道 | 触发 | 做什么 | 会不会红 |
|---|---|---|---|
| CI `docker` 任务 | 每次 push / PR | 构建镜像后扫 HIGH / CRITICAL，阻断合并 | 有可修复漏洞就红 |
| `vulnerability-scan` workflow | 每天 UTC 19:00、`workflow_dispatch`、`pom.xml` / 锁文件 / `Dockerfile` 变更 | 出 SARIF 到 Security 的 Code scanning，报告进 job summary 与 artifact | 从不红，只发现 |

依赖升级由 `.github/dependabot.yml` 每周一推 PR（maven / npm / github-actions / docker 四个生态），
Spring 全家桶、Testcontainers、Jackson、Vue、前端工具链按升级链分组，不开 auto-merge——
每个 PR 都要过 CI 的四个任务，包括 Trivy 门禁。

处置顺序：

1. 看 Security → Code scanning 里的 `container-image` 类别，按包名定位；
2. 有修复版本（`fixed` 列非空）就升依赖。**注意**：Spring Boot BOM 是 `import` 引入的，
   它内部的版本属性（如 `${tomcat.version}`）无法被本仓库覆盖，必须在 `dependencyManagement`
   里显式声明具体 artifact，否则 `dependency:tree` 仍是旧版本，详见 `AGENTS.md` 的 M6-3 段；
3. 上游没有修复版本时不要降级或换组件硬顶，记进 `docs/security-audit.md` 的「接受风险」并在
   `alerts` 之外单独跟踪；Trivy 的 `ignore-unfixed: true` 保证这类问题不会每天红一次。

本地复现：

```bash
docker build -t yichen-pay:scan .
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock \
  aquasec/trivy:latest image yichen-pay:scan --severity HIGH,CRITICAL --ignore-unfixed
```

## 配置项必须有人读

Spring 不会因为「yml 里写了配置但没人读」而报错：`@Value` 拿默认值、`@ConfigurationProperties`
（未加 `@Validated`、`ignoreUnknownFields` 默认 true）把没对上的键直接忽略——运维改了 yml、重启、
行为没变，日志里不会有任何提示。所以在 CI 的 `docs` 任务里有一道门禁（ADR 0143）：

```
python3 scripts/check_config_keys.py
```

它扫 `yichen-pay-app/src/main/resources/application*.yml` 里所有 `yichen.*` 叶子键，要求每个键能被下面
三种读取形态之一解释。这个脚本只做 yml → 代码一个方向；反方向（代码读的键必须在 yml 里有定义）
由 `check_config_defaults.py` 守，见本节末尾的「反方向」与 ADR 0201：

- 任意位置的 `${yichen.x.y}` 占位符（`@Value`、`@Scheduled(cron=…)` 都算；嵌套的
  `${a:${b:c}}` 两个键都会命中）
- `@ConditionalOnProperty` 的 `name`（有 `prefix` 时拼起来）
- `@ConfigurationProperties(prefix = "…")` 下逐段对字段（`maxAttempts` 与 `max-attempts` 是同一个键）

当前 `[OK] 87 个 yml 叶子键全部可溯源：占位符/条件注解 67 个键，@ConfigurationProperties 4 个前缀；
2 个无默认值占位符都在 yml 里有定义`。

同一个脚本还有一条**窄化反向**（ADR 0144）：**没写默认值的占位符**必须在 yml 里有定义。区别在后果——
`@Value("${yichen.x}")` 缺 yml 会让应用**启动就崩**（`Could not resolve placeholder`），且报错要到起
上下文或起容器时才出现。脚本看匹配结束的
下一个字符：紧跟 `}` 就是没写默认值，`${yichen.x:}` 的空默认值算已定义（键已在 context 里、环境变量
只管取值）。当前只有 `yichen.stripe.secret-key` 与 `yichen.stripe.webhook-secret` 两个这样的键，都绑在
`${STRIPE_SECRET_KEY:}` / `${STRIPE_WEBHOOK_SECRET:}` 上。新增这类 `@Value` 时忘了在 yml 补键，CI 会直接报出
键名；真要一个必填项，把它写成 `${ENV:}` 并在 yml 里定义，语义一样但本地启动不会崩。

带默认值的占位符缺 yml 曾经完全豁免（只是静默取默认值，启动不崩）。这个豁免不再成立：
`${yichen.x:默认值}` 也必须在 yml 里有那一行，且默认值两侧一致——见本节末尾的「反方向」（ADR 0201）。

### compose 的环境变量必须被配置读到（ADR 0145）

同一道门禁还有第二个脚本，守的是「yml 的 `${NAME}` ↔ compose 的 `environment`」这一跳：

```
python3 scripts/check_compose_env.py
```

`docker-compose.yml` 里 `app` 服务设的每个变量名，都必须作为 `${NAME}` 出现在 `application*.yml`。
只查这个方向：yml 声明了 `${NAME:默认值}` 而 compose 没设是正常的（`./mvnw spring-boot:run`、
`docker run`、k8s 都不经过这份 compose）。当前 `app` 的 18 个变量全部命中，yml 共 96 个占位符。

这一步为什么必须有：compose 把 `YICHEN_API_KEY` 拼成 `YICHEN_API_KYE` 时——

- 容器照常启动，`/actuator/health` 照常 `UP`；
- yml 的 `${YICHEN_API_KEY:}` 取到空默认值，`ApiKeyFilter` 判定密钥为空 → **API 鉴权被静默关闭**；
- `docker compose config` 不报错，其余四个 CI job 也全绿。

排障：`compose up` 之后行为与本地 `spring-boot:run` 不一致时，先跑这个脚本，再看 `docker compose
config` 里那个变量在不在。已知不覆盖：`env_file`、Kubernetes manifest。

同一个脚本的第二段查**两边默认值是否一致**（ADR 0146）。同一条配置在 yml 与 compose 各写一遍默认值时，
两处不一致会让 `spring-boot:run` 与 `compose up` 行为不同，而两边的测试都是绿的：

```
[OK] 比较了 15 个变量：14 个两边默认值一致，1 处已申明差异，3 个是字面量或非同引用形态不比较
```

- 只比 `${同一变量:-默认值}` 这种形态；`DB_URL` 之类字面量（容器里主机名是 `postgres`）与
  `${OTHER:-x}` 只计数不比较。
- 嵌套默认值会先展开：`${YICHEN_GATEWAYS:${YICHEN_GATEWAY:fake}}` 算作 `fake`。
- 故意的差异（例如本地演示把 `dev-endpoints` 放宽成 `true`）必须在该行**上一行**写
  `# compose-default-ok: 理由`；理由留空不算豁免，标了豁免但两边其实一致会报「多余的标记」——
  参数已经改成一致、标记还留着，下次真漂移时它会替新问题挡住门禁。

排障顺序：配置改了不生效时，先跑这个脚本看键有没有人读；通过了再怀疑 `@Value` 的默认值、环境变量名
（`${YICHEN_…:默认值}` 里的占位符拼错同样静默取默认值）与实际生效的 profile。

已知不覆盖：`@ConfigurationProperties` 的**层级**错误（字段名对得上但套错一层）、值的类型与单位
（`3000` 写成 `3` 秒）、`src/test/resources/application-test.yml`、用字符串拼出来的占位符键
（`"${yichen." + name + "}"`，当前 0 处）。

### 反方向：Java 读的键必须在 yml 有定义（ADR 0201）

上面那个脚本只查「yml 的键有人读」。反过来——代码读的键在 yml 里有没有那一行——过去只对**没写默认值**
的占位符成立（ADR 0144），`${yichen.x:默认值}` 一律豁免；而豁免会积累：本轮实测曾有 16 个键只活在注解里，
其中 6 个已被 `docs/operations.md` / `docs/api.md` / `docs/state-machine.md` 当成「可配置」写出来了。

```
python3 scripts/check_config_defaults.py
```

八条判定：

| 段 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 | 注解里的每个 `yichen.*` 键在 `application*.yml` 有叶子键 | 运维照文档加键，层级写错（`billing.charge-retry-delays-days`）Spring 忽略未知键，不生效也不报错 |
| R2 | 注解默认值 == yml 的默认值（`${ENV:v}` 取最内层 `v`） | 两边默认值不同：`spring-boot:run` 与容器里行为不一样，各自测试都绿 |
| R3 | 每个 yml 的 `yichen.*` 键都进「配置参考」表 | 键存在但没人知道，配错了没对照 |
| R4 | 表里写的默认值 == yml 的默认值 | 文档教人配一个过时值 |
| R5 | 表里不得有 yml 已删掉的键 | 配置项删了，文档还在教人配它 |
| R6 | yml 的 yichen 键 ≥ 85、注解键 ≥ 60、表行 ≥ 85 | 解析器退化后空真全绿（ADR 0165） |
| R7 | 安全审计报告 11 处安全默认值 == yml 默认值 | 审计报告写旧默认值，安全评审按旧口径放行（ADR 0247） |
| R8 | 会话 / CSRF Cookie 加固声明 == yml 与 `ConsoleSecurityConfig` | 审计报告写 `HttpOnly` / `SameSite=Lax` / CSRF 复用配置，但 yml 或装配代码已改，审计口径静默过期（ADR 0249） |

```
[OK] 配置键三方一致：yml 87 个 yichen 键（共 102 个叶子）都有代码读、注解默认值与 yml 默认值逐键相同；
     注解 63 个键全部在 yml 有定义；配置参考表 87 行与 yml 双向咬合；安全审计报告 11 处默认值与 yml 一致、
     会话 Cookie 加固 6 处一致，见 ADR 0247 / ADR 0249（ADR 0201）
```

为什么不把带默认值的占位符直接禁掉：ADR 0144 论证过，缺键时启动会因为没有默认值而崩，写默认值是
让本地能起的最低要求。所以这里不禁止，改为要求「yml 里必须有那一行，且取值与注解一致」。

不做的两件事：把键机械翻译成环境变量名（`yichen.reconciliation.zone` 绑的是 `YICHEN_RECON_ZONE`，
缩写是历史约定，强行统一会逼改环境变量名，让存量部署静默失效），以及再验一遍
`@ConfigurationProperties` 前缀类（ADR 0153 已守）。

排障：改了 yml 却不生效，先跑 `check_config_defaults.py` 确认这个键确实被代码读到且默认值没打架，再怀疑
profile 覆盖与实际生效的环境变量。

### 观测栈内部的引用必须互相咬得上（ADR 0148）

`deploy/observability/` 与 `docker-compose.yml` 之间全是字符串引用，第六个脚本把它们钉在一起：

```
python3 scripts/check_observability_wiring.py
```

六条判定，每条写错都是「栈起来了但某处静默空/静默不响」：

| 引用 | 被引用 | 写错的后果 |
|---|---|---|
| 面板 `datasource.uid` | provisioning 的 `uid` | 面板全报 Datasource not found，一片空 |
| 数据源 `url` 的 `host:port` | compose 该服务的容器端口 | 面板 connection refused |
| 面板供给 `path` | grafana 卷挂载 + 宿主目录有 JSON | 面板不出现，Dashboards 页空 |
| `--config.file` / `rule_files` | prometheus 卷挂载 + 宿主文件 | Prometheus 起不来（这条是显性失败） |
| `prometheus.yml` 的 `${ENV}` | prometheus 服务的 `environment` | 容器启动失败（显性） |
| `job="…"` / `instance="…"` | `job_name` / 静态 targets | **告警永不触发、面板画空线** |

最后一条最要紧：全栈只有 `YichenAppDown`（`up{job="yichen-pay"} == 0`）一条「应用整体不可用」的告警，
抓取 job 改名而告警没跟，这条就哑了——而 `promtool test rules` 用的序列是测试文件里自己写的 `job` 标签，
它照样绿。

排障：`compose --profile observability up` 之后面板空 / 告警不响，先跑这个脚本；它报 OK 再去
Prometheus `/targets` 与 `/rules` 看运行态。

### 面板里的数字、图例与引用对得上单一来源（ADR 0215）

第 58 个脚本 `check_dashboard_facts.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_dashboard_facts.py
```

面板 JSON 里除了查询 expr，还有一层手写的第二事实。它写错不会让任何构建失败，Grafana 照常画线：

| 判定 | 面板里的手写事实 | 单一来源 |
|---|---|---|
| R1 标题计数 | 标题「应装 14」 | 源码 `@Scheduled` 方法数（去注释计数） |
| R1 标题计数 | 标题「10 分钟 / 1 小时增量」 | 该面板所有 target 的查询窗口（含展开到的记录规则 `[10m]` / `[1h]`） |
| R2 阈值配色 | `fieldConfig.thresholds` 的数字阈值与颜色 | 按序列名唯一关联到的告警：`> scalar(记录规则)` 取 `vector(N)` 且 red；`> N` 取 `N+1` 且 red；`== N` 取 `N+1` 且 green |
| R3 图例模板 | `legendFormat` 的 `{{label}}` | 该 target 查询结果可用标签（聚合 `by` 只保留列出的，`without` 从注册 tag 减，否则注册 tag 并集 + 抓取标签白名单） |
| R4 面板名引用 | `docs/operations.md` / `alerts.yml` / `README.md` 里按中文引号引用的面板名 | 面板标题（且标题两两不同） |
| R5 阈值上色句 | `docs/operations.md` 里写死的阈值上色数字（见「等锁超时」一节正文） | 面板数字阈值集合 |
| R6 面板结构 | panel id / title / target refId、expr、datasource.uid、gridPos | 唯一非空且格子不重叠 |

最后一段是自证下限（ADR 0165）：面板 ≥ 10、`@Scheduled` 方法 ≥ 12、告警规则 ≥ 10、数字阈值面板
≥ 2、带占位符的 legendFormat target ≥ 4、面板名引用 ≥ 3、阈值上色文档句 ≥ 1；解析不到下限
退出码 2，业务不一致退出码 1。

排障：改了阈值记录规则 `yichen:lock_timeouts:threshold`（ADR 0139）或加了定时任务后先跑本脚本，
再跑 `promtool check/test`；它红时按报错里的面板标题定位到 `yichen-pay-overview.json` 对应块。

### 文档与告警测试注释里写死的数量对得上单一来源（ADR 0216）

第 59 个脚本 `check_ops_doc_counts.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_ops_doc_counts.py
```

本页与 `alerts_test.yml` 文件头里写着不少「现在有多少」：几个 `@Scheduled` 方法、几个类、几个 task、
默认几个真的在跑、几个 cron 带 zone、几个定时配置键、测试文件覆盖几条告警、每条至少几个断言。
它们是手抄的第二事实，源码与规则一改不会跟着变，也没有任何构建会失败：

| 判定 | 文档/注释里的手写数字（句式见下文脚本判定） | 单一来源 |
|---|---|---|
| R1 | 方法数句与括号里的类数 | 去注释后的 `@Scheduled` 注解数与含它的文件数 |
| R2 | task 名个数与「方法体里的字面量」个数 | `jobMetrics.failed("…")` 的不同 task 名数与 `@Scheduled` 方法数 |
| R3 | 默认在跑 / 总数 / 被 `@ConditionalOnProperty` 关掉 / 首句 `return` 早退 四个数 | 代码形态 + yml 默认值推导的三态（复用 ADR 0210 的 `expected_state`） |
| R4 | cron 型注解个数与 `fixedDelayString` 任务个数 | `@Scheduled` 注解块的属性形态，两者之和等于方法数 |
| R5 | 定时配置键清单的条目数（「全部列在这里」句） | 紧随其后的清单表行数；行键不重复、都在 `application.yml` 有定义、`@Scheduled` 引用的键全在表里 |
| R6 | `alerts_test.yml` 后的「短 for 规则」条数 | 该文件里出现过的不同 `alertname` 数；全部 `alerts_test*.yml` 的 alertname 并集 == `alerts.yml` 的告警条数 |
| R7 | 文件头的覆盖告警数与「每条至少几个断言」 | 文件里断言的告警数；每条告警断言数不少于头部承诺，且「不触发」（`exp_alerts: []`）与「触发」两类断言齐全 |

最后一段是自证下限（ADR 0165）：`@Scheduled` 方法 ≥ 12、告警 ≥ 10、短 for 规则 ≥ 10、
定时配置键表 ≥ 15 行、带断言的告警 ≥ 10；七个数字句式各须命中恰好一次（0 次＝措辞被改、2 次＝
复制了一份，守卫失去锚点直接判红）。源码 / 告警解析不到下限退出码 2，业务不一致退出码 1。

排障：加了一个 `@Scheduled` 方法、改了一条告警或给配置表加了一行后先跑本脚本，按报错里的
句子定位到 `docs/operations.md` 的对应块或 `alerts_test.yml` 的文件头；R7 报「缺一类断言」时
要补的是该告警的**反方向**断言（没超过阈值时不响），而不是改小头里的数字。

### 文档里复述的校验脚本输出必须与实跑一致（ADR 0217）

第 60 个脚本 `check_ops_doc_outputs.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_ops_doc_outputs.py
```

本页多处把某个校验脚本的 `[OK]` 输出或「当前实测」抄进了正文（配置叶子键、占位符、compose 变量、
默认值比对、按钮与状态字面量、脚本登记簿的总数与分布）。它们是手抄的第二事实：源数据、脚本或 CI
接线一改，脚本自己会红、正文不会跟着变，也没有构建会失败。本脚本把六处引用对应的依赖脚本重新跑
一遍，拿实跑输出比对：

| 判定 | 文档里复述的内容 | 单一来源（脚本实跑） |
|---|---|---|
| R1 | 行内引用的「`[OK] … 个 yml 叶子键…`」整段 | `check_config_keys.py` 输出（去空白与反引号后逐字相等） |
| R2 | 「`app` 的 N 个变量全部命中，yml 共 M 个占位符」 | `check_compose_env.py` 第一段输出 |
| R3 | 贴出的「比较了 N 个变量：…」整行 | `check_compose_env.py` 第二段输出 |
| R4 | 贴出的「配置键三方一致：…（ADR 0201）」整段（跨行压平） | `check_config_defaults.py` 输出 |
| R5 | 「当前实测：N 个按钮 / … / M 个已登记状态域」六个数 | `check_console_button_states.py` 输出 |
| R6 | 「当前实测：N 个脚本，`docs` job X 个 + `console` job Y 个；…」 | 登记簿脚本实跑输出 + 它自带的 job 分布 / 序号 / 退役登记 |

最后一段是自证下限（ADR 0165）：依赖脚本必须返回 0 且输出解析出的数字不得低于下限；六个句式各须
命中恰好一次（0 次＝措辞被改、2 次＝复制了一份）。依赖脚本失败或解析不到下限退出码 2，业务不一致
退出码 1。

首跑抓到 4 处既有漂移：正文写「yml 共 68 个占位符」实际 96；「共 101 个叶子」实际 102；脚本登记簿
写「`docs` job 22 个 + `console` job 37 个」实际 23 + 36（本期新脚本进 docs job 后为 24 + 36）；序号
区间写「25–59 连续」实际现役从 26 起（25 是已退役的 `check_status_literals`，本期新脚本后为 26–60）。
均已按实跑修正。

排障：改了配置、compose、前端按钮或 CI 接线后先跑本脚本，按报错定位到 `docs/operations.md`
对应句子并改成实跑输出；不要为了过脚本去改文案里的句式，锚点变了会命中 0 次。

### 告警触发条件对得上规则（ADR 0218）

第 61 个脚本 `check_alert_doc_facts.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_alert_doc_facts.py
```

本页「告警与处置」表的第二列手写着每条告警的阈值、聚合窗口与持续时间；ADR 0140 只查告警名在表里
有一行，不看这一行写得对不对。改了 `alerts.yml` 的阈值 / `for` / 窗口后，文档表可能还停在旧口径。
脚本逐条解析规则与文档表行，按秒比较：

| 判定 | 规则来源 | 文档该行必须写出 |
|---|---|---|
| R1 聚合窗口 | 展开记录规则后 expr 里的每个 `[N单位]` | 等价时长（「10 分钟」与 `10m` 都认） |
| R2 持续时长 | 规则的 `for: X`（没有则不得声明） | 恰好一个「持续 X」且按秒相等 |
| R3 业务阈值 | `> N` / `>= N` / `== N` 等（0 与 1 是开关边界不算）与 `> scalar(记录规则)` 的 `vector(N)` | 原数字或等价时长（如 `86400` 写成「24 小时」） |
| R4 文档表 | `alerts.yml` 的告警集合 | 每条恰好一行，表内不得有规则里没有的名字 |

自证下限（ADR 0165）：告警 ≥ 14、文档表行 ≥ 14、带 `for` 的告警 ≥ 12、带窗口的告警 ≥ 6、
业务阈值 ≥ 6；规则解析退化退出码 2，业务不一致退出码 1。

首跑抓到 6 行触发条件漏写持续时间（`YichenAppDown`、`YichenOutboxPendingStuck`、
`YichenOutboxDeadBacklog`、`YichenWebhookBacklogAlerting`、`YichenRefundProcessingStuck`、
`YichenReconciliationTicketsOpen`），其中 `YichenOutboxPendingStuck` 同时漏写了 `max_over_time`
的 5 分钟窗口；均已补上「（持续 …）」。

### 文档里的工具链版本对得上仓库配置（ADR 0219）

第 62 个脚本 `check_toolchain_versions.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_toolchain_versions.py
```

README、quickstart、code-style 里手写着一批「运行这个仓库需要什么」的声明——`./mvnw` 固定哪个
Maven、JDK / JRE 主版本、Node 主版本。它们与仓库真实配置是两份独立事实，写错不会让任何构建失败。
首跑实测：M59 已把 Maven Wrapper 升到 `3.10.3`，三份文档仍把 Wrapper 版本写成 3.9.9。

| 判定 | 仓库来源 | 必须一致的对象 |
|---|---|---|
| R1 Maven Wrapper | `.mvn/wrapper/maven-wrapper.properties` 的 `distributionUrl` | 文档中 `./mvnw` / `Maven Wrapper` 旁的「固定 X」 |
| R2 JDK 基线 | 根 `pom.xml` 的 `<java.version>` | Dockerfile 构建/运行阶段 temurin 主版本、CI `java-version`、文档「JDK N」、README「JRE N」 |
| R3 Node 基线 | `yichen-pay-app/pom.xml` 的 `<nodeVersion>` 主版本 | CI `node-version`（console job 直接跑 npm） |

自证下限（ADR 0165）：Wrapper 文档声明 ≥ 3 处、JDK 文档声明 ≥ 3 处、JRE 文档声明 ≥ 1 处；
源配置解析不到或声明数不足退出码 2，业务不一致退出码 1。只扫使用者文档，`docs/adr/` 与
`CHANGELOG.md` 是历史记录，README 的 Roadmap 章节也跳过，均不纳入。修法：`README.md`、
`docs/quickstart.md`、`docs/code-style.md` 的旧版本号 3.9.9 改成 3.10.3。

### README 与文档站首页的模块表对得上 Maven 依赖（ADR 0220 / ADR 0244）

第 63 个脚本 `check_module_dependencies.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_module_dependencies.py
```

README 与 `docs/index.md` 各自的「## 模块」表列着模块的职责与依赖，与根 `pom.xml` 的
`<modules>`、各模块 `pom.xml` 的内依赖是独立事实。M172 首跑实测：`yichen-pay-app` 的
`pom.xml` 直接依赖 core、ledger、adapter-stripe，README 只写了 core，漏了 ledger 与
adapter-stripe；M196 扩展时发现文档站首页的同一张表仍沿用旧的 `core`（上次只修了 README）。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 模块集合 | 根 `pom.xml` `<modules>` | README 与 `docs/index.md` 两张表第一列分别双向一致、每个模块恰好一行 |
| R2 依赖声明 | 各模块 `pom.xml` 非 test 的 `io.github.rock` 直接依赖 | 两张表「依赖」列 token（全名或去 `yichen-pay-` 前缀简称） |
| R3 反向覆盖 | 模块 `pom.xml` 每条内依赖 | 必须分别出现在两张表各自该行「依赖」列 |
| R4 职责一致（ADR 0244） | README / `docs/index.md`「职责」列 | 同一模块两份职责不能为空且必须逐字一致 |
| R5 自证下限（ADR 0165） | 各工件 | 模块 ≥ 5、两张表各 ≥ 5 行、内依赖边 ≥ 4、职责配对 ≥ 5 |

缺文件、根 pom 或任一表解析为空、模块 `pom.xml` 缺失、内依赖指向 reactor 之外、低于下限都退出码
2，业务不一致退出码 1。修法：README 与 `docs/index.md` 的 `yichen-pay-app` 行依赖都改成
`core、ledger、adapter-stripe`。

### 告警注解数字对得上规则与配置（ADR 0221）

第 64 个脚本 `check_alert_annotation_facts.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_alert_annotation_facts.py
```

每条告警的 `annotations.summary` / `description` 是值班第一眼看到的话，里面写死的阈值、聚合窗口、
持续时间与规则文件、`application.yml` 默认值是两份独立事实。ADR 0218 只守运维文档的告警表，
`promtool test rules` 只验规则语义，注解文案里的数字无人比对。

| 判定 | 规则 / 配置来源 | 注解必须一致的对象 |
|---|---|---|
| R1 summary 数字 | 展开记录规则后的窗口 / `for` / 业务阈值（含 `scalar(记录规则)` 的 `vector(N)`） | summary 每个数字（时长按秒等价、其余按数字） |
| R2 description 连续时长 | 规则的 `for`（没有则不得出现） | description 的「连续 X 时长」 |
| R3 description 默认超时倍数 | `yichen.refund.processing-timeout-seconds` 默认值 × 倍数，且乘积等于业务阈值 | description 的「默认超时 A 秒的 B 倍」 |
| R4 注解完整性 | 每条告警都有非空 summary / description | 缺失即红；双注解、数字 summary 等有自证下限 |

自证下限（ADR 0165）：告警 ≥ 14、双注解齐备 ≥ 14、带数字 summary ≥ 6、数字断言 ≥ 10、
description 连续时长 ≥ 1、默认超时倍数 ≥ 1；规则或配置解析退化退出码 2，业务不一致退出码 1。
首跑零既有漂移（16 条告警 / 8 条数字 summary / 12 处断言）。

### API 文档限额数字对得上配置与代码常量（ADR 0222）

第 65 个脚本 `check_api_doc_limits.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_api_doc_limits.py
```

`docs/api.md` 里的限流次数、请求体上限、商户配额默认值、趋势区间、退款明细与分页默认 / 上限，
与 `application.yml` 默认值、`ConsoleSupport` / `ConsoleQueryRepository` 常量、控制器
`@RequestParam(defaultValue = ...)` 与 `requireRange(...)` 是两份独立事实。配置或代码改大改小，
文档原地不动，任何构建都不会失败。

| 判定 | 来源 | 文档必须一致的对象 |
|---|---|---|
| R1 限流默认 | `yichen.rate-limit.requests-per-minute` 的 yml 默认值 | 「默认每来源 IP N 次/分钟」 |
| R2 请求体默认 | `yichen.max-request-body-bytes` 的 yml 默认值 | 「请求体默认最大 X B/KiB/MiB」（按字节换算） |
| R3 商户配额默认 | `yichen.rate-limit.merchant-requests-per-minute` 的 yml 默认值 | 「`YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE`（默认 N 关闭）」 |
| R4 支付趋势区间 | `ConsoleSupport.DEFAULT_TREND_DAYS` / `MAX_TREND_DAYS` | 「默认近 N 天」「上限 M 天」 |
| R5 对账趋势区间 | 同一对常量 | 「空日补 0、默认 N 天、上限 M 天」 |
| R6 退款明细上限 | `ConsoleQueryRepository.REFUND_DETAIL_LIMIT` | 「按创建时间倒序，最多 N 条」 |
| R7 重跑历史分页 | `ConsoleReconciliationController.listRerunLogs` 注解默认值与 `requireRange` 上限 | 「rerun-logs?...（`limit` 默认 N、上限 M）」 |
| R8 价目迁移历史分页 | `ConsolePlanController.listMigrations` 注解默认值 | 表格行「版本倒序，`limit` 默认 N」 |

自证下限（ADR 0165）：文案锚点 ≥ 8（每个恰好命中 1 次）、数字断言 ≥ 10；yml 键 / Java 常量 /
控制器方法解析不到或命中多处退出码 2，数字不一致、锚点 0 次或 2 次退出码 1。首跑零既有漂移
（8 组 / 11 个数字）。

### API 文档复述的控制台路径守卫输出与实跑一致（ADR 0223）

第 66 个脚本 `check_api_doc_outputs.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_api_doc_outputs.py
```

`docs/api.md` 末尾把 `check_console_api_paths.py` 的 `[OK]` 输出整段抄进正文，下一条 bullet 又
复述了一次「契约里有 104 个控制台操作」。前端加删调用、契约增删控制台操作后，路径守卫自己会红或
输出变了，`docs/api.md` 原地不动，任何构建都不会失败。

| 判定 | 单一来源 | 文档必须一致的对象 |
|---|---|---|
| R1 整段 `[OK]` 引用 | `check_console_api_paths.py` 实跑输出整行 | 「当前 `[OK] …`」整段（去空白与反引号后逐字比较） |
| R2 bullet 操作数 | 实跑输出「契约里控制台的 M 个操作」 | 「只查「前端 → 契约」一个方向：契约里有 N 个控制台操作」 |

自证下限（ADR 0165）：调用 ≥ 80、方法 + 路径 ≥ 80、路径 ≥ 70、契约操作 ≥ 80；依赖脚本返回非 0、
输出解析不到或低于下限退出码 2；整段文案不一致、bullet 数字不一致或两个句式命中数不是 1 退出码 1。
首跑零既有漂移（103 处调用 / 103 个「方法 + 路径」 / 91 个路径 / 104 个操作）。

### 告警测试 input_series 指标名可溯源到注册指标（ADR 0224）

第 67 个脚本 `check_alert_test_series.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_alert_test_series.py
```

ADR 0141 只扫 `alerts.yml` 与面板 expr，ADR 0154 / 0213 只看带 label 等值 matcher 的序列，
告警语义测试自己喂的 `input_series` 指标名无人比对。`promtool test rules` 对不存在的指标名不报错：
期望「不触发」的用例里写错名等于喂空集，测试反而假绿。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| R1 指标名可溯源 | `check_metric_names.py` 的注册点扫描与后缀归一化（ADR 0141） | 全部 `alerts_test*.yml` 每条 `- series:` 的指标名；`up` 走内置白名单 |
| R2 外部指标判红 | `yichen_*` 前缀 | 非 `yichen_*` 且不在白名单的序列名直接报错 |
| R3 自证下限（ADR 0165） | 测试文件 / 注册指标 | 文件 ≥ 2 且均含 `input_series:` 块、序列行 ≥ 20、唯一指标名 ≥ 15、注册指标 ≥ 50 |

文件缺失、解析不到 `series:` 行或低于下限退出码 2；指标名不可溯源退出码 1。首跑零既有漂移
（2 个文件 / 27 条序列 / 20 个唯一指标名，含 `up`；注册指标 71 个）。

### API 文档其余限额与默认值对得上配置和代码常量（ADR 0225）

第 68 个脚本 `check_api_doc_remaining_limits.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_api_doc_remaining_limits.py
```

ADR 0222 只守住 `docs/api.md` 里八组限流 / 请求体 / 区间 / 分页上限，并在已知限制里点名了其余手写
运营数字。这些数字与 `application.yml` 嵌套默认值、Java 常量、控制器注解默认值与 `requireRange`
上限是两份独立事实，改配置或改代码常量不会让文档跟着变。

| 判定 | 单一来源 | 文档必须一致的对象 |
|---|---|---|
| R1 结案备注上限 | `ManualReviewService.NOTE_MAX` | 「，备注 0–N 字」 |
| R2 撤销原因上限 | 同一 `NOTE_MAX` | 「撤销原因必填 1–N 字」 |
| R3 账本入口等锁上限 | `yichen.console.ledger.lock-timeout-ms` yml 默认值 | `` `yichen.console.ledger.lock-timeout-ms`，默认 Nms `` |
| R4 退款回写等锁上限 | `yichen.refund.lock-timeout-ms` yml 默认值 | `` `yichen.refund.lock-timeout-ms`，默认 Nms `` |
| R5 人工介入窗口 | `yichen.console.overview.manual-action-window-hours` yml 默认值 | `` `…manual-action-window-hours`（默认 N， `` |
| R6 账本巡检分页 | `ConsoleBillingController.ledgerIntegrity` 注解默认值与 `requireRange` 上限 | 「（默认 N、上限 M，支付链与退款链各算）」 |
| R7 批量工单区间 | `MAX_BATCH_TICKETS` / `ReconciliationService.REMARK_MAX_LENGTH` | 「ids 去重后 1..N，`remark` trim 后 1..M 字」 |
| R8 重跑对比明细上限 | `ReconciliationServiceImpl.RERUN_DETAIL_LIMIT` | 「明细每组最多 N 条」 |
| R9 逾期宽限期默认 | `yichen.billing.past-due.grace-days` yml 默认值 | `` `…past-due.grace-days`（默认 N 天） `` |

yml 默认值按嵌套路径解析（`lock-timeout-ms` 在 ledger / refund 两处同名叶子键，按叶子名会命中两处）；
控制器方法体按 `\n    }` 截断，避免固定窗口扫到下一个方法。自证下限（ADR 0165）：锚点 ≥ 9（每个恰好
命中 1 次）、数字断言 ≥ 11；yml 键 / Java 常量 / 控制器方法解析不到或命中多处退出码 2，数字不一致、
锚点 0 次或 2 次退出码 1。首跑零既有漂移（9 组 / 11 个数字：结案备注 0–512、撤销 1–512、锁上限
3000/3000ms、人工窗口 24h、账本巡检 200/1000、批量工单 200/200、重跑明细 200、逾期宽限 7 天）。

### 静态守卫必须读取全部告警规则文件（ADR 0240）

ADR 0239 只收敛了「规则文件接线」，但 11 个内容型守卫仍各自硬编码
`ALERTS = ROOT / "deploy/observability/alerts.yml"`：新增第二个规则文件（如 `alerts_extra.yml`）
后，新文件里的告警名 / 注解阈值 / 指标名 / label 取值 / 抓取选择器 / `app:端口` 都不在守卫视野内。
本项把清单发现抽成共享模块 `scripts/observability_rule_files.py`（不是 `check_*.py`，脚本总数仍
79）：

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| 共享发现入口 | `scripts/observability_rule_files.py` | `rule_files()` 按文件名返回 `alerts*.yml`（排除 `alerts_test*`），空集打印 `[FAIL]` 退出码 2；`all_text()` 按换行拼接全部规则文件 |
| 11 个内容型守卫 | `check_alert_coverage.py` / `check_alert_annotation_facts.py` / `check_alert_doc_facts.py` / `check_dashboard_facts.py` / `check_metric_label_values.py` / `check_metric_labels.py` / `check_metric_names.py` / `check_observability_wiring.py` / `check_ops_doc_counts.py` / `check_scheduled_failures.py` / `check_server_port.py` | 全部经 `obs_rules.rule_files()` / `all_text()` 读取，逐文件报错位置带真实文件名；`check_server_port.py` 的 `app:端口` 改为全部规则文件合计恰好 1 处、全部 `alerts_test*.yml` 合计恰好 1 处 |
| R7 禁止回退硬编码（扩展自第 79 个脚本 `check_alert_rule_files.py`） | `scripts/check_*.py` | 赋值语句不得再出现单规则文件路径常量（`ALERTS_OLD = ROOT / ".../alerts.yml"`），出现即 exit 1；`MIN_GUARD_SCRIPTS = 50` 自证扫描到足够多校验脚本，低于下限 exit 2 |

首跑 12 个受影响守卫全部 `[OK]`，零既有漂移；31 段反向验证（12 基线 + V1–V16 变异与正对照）全通过。

### 告警规则文件清单必须单一来源（ADR 0239）

第 79 个脚本 `check_alert_rule_files.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_alert_rule_files.py
```

`deploy/observability/alerts*.yml`（排除 `alerts_test*.yml`）是 Prometheus 告警 / 记录规则文件
清单。新增第二个规则文件只把文件放进目录时，`prometheus.yml` 的 `rule_files`（生产加载清单）、
CI 的 `promtool check rules`、`docs/operations.md` 本地命令与每个 `alerts_test*.yml` 的
`rule_files:` 四处任何一处漏改都不会让现有检查失败——Prometheus 正常启动但新规则永远不评估。
脚本把目录 glob 作为唯一清单，逐处核对：

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 单源发现 | `deploy/observability/alerts*.yml`（排除 `alerts_test*.yml`） | 至少 1 个，可解析、非空、顶层 `groups:` 非空、无顶层 `tests:` |
| R2 Prometheus 加载清单 | `prometheus.yml` 的 `rule_files` | `/etc/prometheus/<name>.yml` 形式，集合与清单相等，无重复 |
| R3 CI 语法校验命令 | `.github/workflows/ci.yml` 的 `docs` job | `promtool … check rules` 恰好 1 条，`/rules/<name>` 参数无重复、不漏、不多 |
| R4 运维文档本地命令 | `docs/operations.md` 的 `--entrypoint promtool … check rules` 行 | 恰好 1 条，文件参数顺序与 CI 命令逐项相等 |
| R5 语义测试引用规则 | 每个 `alerts_test*.yml` 的顶层 `rule_files` 列表 | 裸文件名，集合与规则清单相等，无重复、不漏、不多 |
| R6 自证下限（ADR 0165） | 各工件 | 规则文件 ≥ 1、测试文件 ≥ 2、三处命令各 1 条且至少 1 个文件参数 |
| R7 禁止单文件硬编码（ADR 0240） | `scripts/check_*.py` 赋值语句 | 不得出现单规则文件路径常量，必须走 `observability_rule_files.rule_files()`；校验脚本数 ≥ 50 |

缺失文件 / YAML 解析失败 / 规则文件不足或缺少 `groups` / 结构退化 / 校验脚本少于下限退出码 2；
命令缺失或重复、参数漏 / 多 / 重复、文档与 CI 顺序不一致、测试文件漏引规则、守卫硬编码单规则文件
退出码 1。首跑零既有漂移（1 个规则文件
`alerts.yml`：`prometheus.yml`、CI、`docs/operations.md` 与 2 个测试文件的 `rule_files` 一致）。

### 告警语义测试文件清单必须单一来源（ADR 0238）

第 78 个脚本 `check_alert_test_wiring.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_alert_test_wiring.py
```

`deploy/observability/alerts_test*.yml` 是 `promtool test rules` 的输入清单。新增测试文件只放进
目录时，CI 的 `promtool test rules`、`docs/operations.md` 本地复跑命令、`alerts_test.yml` 文件头
运行示例三处都不会带上它；现有四个静态守卫也曾各自硬编码两个文件名，新文件里的告警名 /
`input_series` / label 取值不会被扫到。脚本把目录 glob 作为唯一清单，反向核对三处命令：

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 单源发现 | `deploy/observability/alerts_test*.yml` 按文件名排序 | 至少 2 个文件，非空且含顶层 `rule_files:` 与 `tests:` |
| R2 CI 命令 | `.github/workflows/ci.yml` 的 `docs` job | `promtool … test rules` 恰好 1 条，`/rules/<name>` 参数无重复、不漏、不多 |
| R3 运维文档本地命令 | `docs/operations.md` 的 `--entrypoint promtool … test rules` 行 | 恰好 1 条，文件参数顺序与 CI 命令行逐项相等 |
| R4 文件头注释 | `alerts_test.yml` 的 `# … --entrypoint promtool … test rules` 行 | 恰好 1 条，文件参数顺序与 CI 命令行逐项相等 |
| R5 自证下限（ADR 0165） | 各工件 | 测试文件 ≥ 2、三处命令各 1 条、每条至少 2 个文件参数 |

缺失文件 / 测试文件不足 2 个 / 文件缺少 `rule_files:` 或 `tests:` / CI YAML 解析失败退出码 2；
命令缺失或重复、参数漏 / 多 / 重复、三处顺序不一致退出码 1。首跑抓到 1 处既有漂移：
`alerts_test.yml` 文件头注释的本地命令只列了短 for 文件、漏掉 `alerts_test_long_for.yml`
（照文件头复跑会跳过 26 小时长 for 规则），已同步补全；四个既有守卫（`check_alert_coverage.py`、
`check_alert_test_series.py`、`check_metric_label_values.py`、`check_ops_doc_counts.py`）也改为从
目录 glob 取测试文件清单，不再硬编码文件名。

### 观测栈运行参数必须单一来源（ADR 0236）

第 77 个脚本 `check_observability_params.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_observability_params.py
```

ADR 0148 只校验观测栈内部的引用（uid、host:port、卷挂载、job 名）能否解析，明确不校验
`scrape_interval` 这类**取值**。观测栈的 profile、Prometheus 抓取间隔、Grafana 匿名只读与管理员
默认口令仍各自手抄在 `docker-compose.yml`、`deploy/observability/prometheus.yml` 与
`docs/operations.md` 里；改任意一处漏改其余不会让构建失败，表现成观测栈起不来、面板空、告警不响，
或文档承诺匿名只读而实际角色可写。脚本只读仓库文件，把这几项参数对齐到单一来源。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 profile 单源 | compose `prometheus` / `grafana` 的 `profiles` | 各恰好 1 个非空字符串且两者相等；`docs/operations.md` 三条 `--profile` 命令 / 说明锚点各恰好命中 1 次且名称相同 |
| R2 Prometheus 抓取间隔 | `prometheus.yml` `global.scrape_interval` | `scrape_interval` / `evaluation_interval` 都是合法正时长；`docs/operations.md`「抓取间隔 N 秒」恰好命中 1 次并换算为秒等于 `scrape_interval` |
| R3 Grafana 匿名只读 | compose `grafana.environment` | `GF_AUTH_ANONYMOUS_ENABLED` 为真、`GF_AUTH_ANONYMOUS_ORG_ROLE` 为 `Viewer`；文档 Grafana 启动表行说明为「总览面板，匿名只读」 |
| R4 Grafana 管理员默认口令 | compose `GF_SECURITY_ADMIN_PASSWORD` | `${ENV:-默认值}` 形态；文档「管理员密码取 `ENV`，未设置时为 `默认值`，仅限本地」恰好命中 1 次且变量名 / 默认值相等 |
| R5 自证下限（ADR 0165） | 各工件 | 服务 ≥ 2、profile 文档锚点 ≥ 3、参数事实 ≥ 7、文档锚点 ≥ 6 |

解析退化 / 缺文件 / YAML 解析失败 / 时长非法 / 低于下限退出码 2；参数不一致、profiles 缺失或
多条、锚点命中 0 / ≥ 2 次退出码 1。首跑零既有漂移（profile=`observability`，2 个服务 / 3 处文档
命令；Prometheus 抓取与评估间隔均 15s、文档 15 秒；Grafana 匿名只读 Viewer；管理员默认口令
`admin` 由 `GRAFANA_ADMIN_PASSWORD` 覆盖；7 项参数事实 / 6 处文档锚点一致）。

### 本地辅助服务端口必须单一来源（ADR 0235）

第 76 个脚本 `check_local_service_ports.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_local_service_ports.py
```

ADR 0231 / ADR 0234 只守应用监听端口与开发代理端口，本地 PostgreSQL、Prometheus、Grafana 三个
辅助服务的端口仍各自手抄在 `docker-compose.yml` 映射、`application.yml` 默认连接串、compose
`app` 的 `DB_URL`、`scripts/smoke.sh` 的 `DB_URL`、Grafana 数据源与 `docs/operations.md` 的入口
文案里。脚本只读仓库文件，把三个辅助服务的宿主 / 容器端口、绑定范围与全部消费者对齐。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 compose 端口映射 | `docker-compose.yml` | `postgres` / `prometheus` / `grafana` 各恰好 1 条 `127.0.0.1:宿主:容器`，宿主与容器端口相等（1:1）且在 1..65535，绑定地址必须是 `127.0.0.1` |
| R2 PostgreSQL 连接 | compose `postgres` 宿主 / 容器端口 | `application.yml` 默认 `spring.datasource.url` 等宿主端口；compose `app` 的 `DB_URL`（主机必须是 `postgres`）与 `smoke.sh` `DB_URL` 等容器端口 |
| R3 Grafana 数据源 | compose `prometheus` 容器端口 | Grafana 数据源 `url` 主机必须是 `prometheus`，端口等于容器端口 |
| R4 运维文档锚点 | 各服务宿主 / 容器端口 | `docs/operations.md` 的 `spring.datasource.url` 配置行、本地启动表 Prometheus / Grafana 入口、排障 Prometheus 数据源地址各恰好命中 1 次 |
| R5 自证下限（ADR 0165） | 各工件 | 服务 ≥ 3、端口事实（宿主 + 容器）≥ 6、绑定 `127.0.0.1` 的服务 ≥ 3、消费者端口 ≥ 8 |

解析退化 / 缺文件 / YAML 解析失败 / 端口不是整数或越界 / 低于下限退出码 2；端口不一致、
绑定范围不对、宿主与容器不是 1:1 或锚点命中 0 / ≥ 2 次退出码 1。首跑零既有漂移（`postgres`
`127.0.0.1:5432→5432`、`prometheus` `127.0.0.1:9090→9090`、`grafana` `127.0.0.1:3000→3000`；
3 个服务均绑定 `127.0.0.1`，8 处消费者一致）。

### 镜像坐标必须单一来源（ADR 0232 / ADR 0242）

第 75 个脚本 `check_image_coordinates.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_image_coordinates.py
```

仓库里的容器镜像坐标是手抄的第二事实：`docker-compose.yml` 与 `scripts/smoke.sh` 各写了一份
PostgreSQL 固定 digest；`prom/prometheus` 的镜像 tag 出现在 compose、CI 两次 promtool、运维文档
两条本地命令与 `alerts_test.yml` 注释里；`Dockerfile` 两个基镜像与 compose 三个外部镜像承诺固定
digest。只改一边不会让构建失败，却会让冒烟跑的数据库、CI / 文档的 promtool 与 compose 实际版本
脱节，或让外部镜像退回浮动 tag。脚本只读仓库文件，把镜像坐标收敛为单一来源。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 PostgreSQL digest | `docker-compose.yml` / `scripts/smoke.sh` | `postgres.image` 与 `PG_IMAGE` 默认值逐字相等，且以 `postgres:` 开头并固定 64 位 sha256 digest |
| R2 Prometheus tag | compose / CI / `operations.md` / `alerts_test.yml` | compose 的 `prom/prometheus:<tag>` 等于 CI（恰好 2 处）、运维文档（恰好 2 处）、告警测试注释（恰好 1 处）全部 tag |
| R3 部署镜像固定 digest | `Dockerfile` / compose 外部服务 | 每个 `FROM`（≥ 2 个）与所有非 `build` 服务（当前 postgres / prometheus / grafana）均满足 `<repo>:<tag>@sha256:<64 位>` |
| R4 自证下限（ADR 0165） | 各工件 | PostgreSQL 锚点 ≥ 2、Prometheus 引用 ≥ 6、compose 固定镜像 ≥ 3、Dockerfile 基镜像 ≥ 2、固定 digest 镜像合计 ≥ 5、安全审计镜像 tag 复述 ≥ 3 |
| R5 安全审计 tag 复述（ADR 0242） | `Dockerfile` / compose / `docs/security-audit.md` | 报告里 `maven:` / `eclipse-temurin:` / `postgres:` 镜像 tag 必须逐字等于部署坐标中的每个 tag 且各恰好 1 次，不得残留旧 tag；纯数字后缀按 host:port 跳过 |

解析退化 / 缺文件 / YAML 解析失败 / 结构不支持 / 低于下限退出码 2，镜像不一致、未固定 digest、
锚点命中 0 次或次数不对退出码 1。首跑零既有漂移（PostgreSQL 2 处同 digest；Prometheus `v3.17.0`
6 处一致；Dockerfile 2 个基镜像 + compose 3 个外部镜像共 5 个均固定合法 digest）；M194 新增 R5
后首跑零漂移（安全审计报告 3 处镜像 tag 与部署坐标一致），15 段反向验证全通过。

### 服务监听端口必须只有 `server.port` 一份来源（ADR 0231 / ADR 0234）

第 74 个脚本 `check_server_port.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_server_port.py
```

`application.yml` 的 `server.port` 是应用监听端口的唯一事实，但镜像 `EXPOSE`、compose 端口映射与
healthcheck、Prometheus 抓取 target、告警文案 `app:8080`、`smoke.sh` / `e2e.sh` 默认地址、OpenAPI
`servers`、运维 / README / SDK / 安全审计文档，以及控制台 Vite 开发端口与代理目标、`load-test.js`
默认地址、README / quickstart / 安全审计里的端口文案都各有一份手抄；改端口时任何一处漏改都不会让
构建失败。脚本只读仓库文件，把全部部署工件、开发代理与文档锚点都对齐到 `server.port` /
`vite.config.ts` 的 `server.port`。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 配置单源 | `application.yml` `server.port` | 1..65535 整数字面量或 `${ENV:默认端口}` 默认值，作为唯一期望端口 |
| R2 镜像与编排 | `Dockerfile` / `docker-compose.yml` | `EXPOSE` 恰好 1 个端口；app 端口映射恰好 1 条且宿主 / 容器端口都相等；healthcheck `localhost:端口` 恰好 1 处 |
| R3 观测栈 | `prometheus.yml` / `alerts.yml` / `alerts_test.yml` | app 静态 target 恰好 1 个 `app:端口`；两个告警文件各恰好 1 处 `app:端口` |
| R4 运行脚本 | `smoke.sh` / `e2e.sh` | `PORT` 默认值、`-p ...:${PORT}:端口` 容器端口、`BASE_URL` 默认地址各恰好 1 处 |
| R5 契约与文档 | `openapi.yaml` / `operations.md` / `README.md` / `sdk.md` / `security-audit.md` | `servers` 的 localhost 地址、11 个文档精确锚点（共 13 个端口数字）、安全审计全部 `localhost:端口` 都相等 |
| R6 自证下限（ADR 0165） | 各工件 | EXPOSE ≥ 1、compose 端口事实 ≥ 3、观测 app 端口 ≥ 3、脚本端口 ≥ 3、文档端口捕获 ≥ 13、OpenAPI localhost 地址 ≥ 1、安全审计端口 ≥ 3、开发端口 ≥ 3、应用端口消费者 ≥ 9 |
| R7 开发代理与压测（ADR 0234） | `vite.config.ts` / `load-test.js` / `README.md` / `quickstart.md` / `security-audit.md` | Vite `server.port` 是开发端口单源；`/api` 代理 target 等于 `server.port`；`load-test.js` 默认地址与 7 个文档精确锚点分别等于开发端口或 `server.port` |

解析退化 / 缺文件 / 端口不是整数 / 低于下限退出码 2，任一处不一致或锚点命中 0 次或 ≥ 2 次退出码 1。
首跑零既有漂移（server.port=8080、vite server.port=5173；Dockerfile 1 处 / compose 3 项 / 观测 3 处 /
脚本 3 处 / 文档 13 处 / OpenAPI 1 处 / 安全审计 3 处 / 开发端口 3 处 / 应用端口消费者 9 处均一致）。
同时 `check_actuator_path.py` 与 `check_context_path.py` 的 compose 健康检查正则改为捕获任意端口
（只取路径组），不再把 8080 写死在守卫里。

### 契约请求体字段的默认值必须与后端实际兜底行为一致（ADR 0230）

第 73 个脚本 `check_request_body_defaults.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_request_body_defaults.py
```

`docs/openapi.yaml` 的 5 个请求体 schema 共 7 处字段级 `default:`（webhook `enabled`、套餐
`periodUnit` / `trialDays` 各两处、批量出单 `limit: 500`、价目迁移 `limit: 200`）承诺的是
「调用方省略字段时后端按这个值处理」；真正决定结果的是后端控制器 / 服务里的兜底表达式与类内
`static final` 常量。两边可以各自漂移，此前没有守卫比对（M178 只比 query 参数，M181 只看 `default`
是否满足自身约束）。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 双向登记 | 契约 `requestBody` 引用的 schema | 每个带 `default` 的 `(schema, field)` 在登记表有证据；登记表每项在契约仍存在 |
| R2 兜底表达式唯一 | 后端文件 + 正则 | 表达式恰好命中 1 次；兜底值可为标量字面量或同文件 `static final` 常量 |
| R3 值相等 + DTO 字段 | 兜底解析值 / 同名 `record` | 契约 `default` 与后端兜底按类型严格相等；同名 record 恰好 1 个且含该字段 |
| R4 自证下限（ADR 0165） | 契约 / 代码 | 请求体操作 ≥ 30、唯一 schema ≥ 25、带默认值 schema ≥ 5、默认值字段 ≥ 7、已解析证据 ≥ 7、证据文件 ≥ 4、DTO record ≥ 5 |

解析退化 / 缺文件 / 不支持的字面量形状 / 低于下限退出码 2，表达式 0 次或 2 次命中、默认值不一致、
登记与契约不双向退出码 1。首跑零既有漂移（7 个默认值 / 5 个 schema / 7 条兜底一致 / 5 个后端文件 /
5 个 DTO record / 35 个请求体操作）。

### 契约 schema 的默认值必须满足自身约束（ADR 0229）

第 72 个脚本 `check_contract_defaults.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_contract_defaults.py
```

`docs/openapi.yaml` 里 48 处 `default:` 紧挨着同一个 schema 的 `type` / `minimum` / `maximum` /
`enum` 等约束，但此前没有守卫比对：默认值落在非法区间、不在枚举里或类型不符时，按文档省略字段的
调用方拿到的结果与契约承诺不符。M178 只比对 query 默认值与后端 `@RequestParam(defaultValue)`，
并在已知限制里明确不看区间。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 类型合法 | 同一 schema 的 `type` | `default` 必须符合 integer / number / boolean / string / array / object（整数不接受 bool） |
| R2 区间合法 | 同一 schema 的 `minimum` / `maximum` / `exclusive*` | 数值默认值落在闭区间内（exclusive 边界值也判红），`minimum > maximum` 的倒置区间也报错 |
| R3 枚举与长度合法 | 同一 schema 的 `enum` / `minLength` / `maxLength` / `pattern` / `minItems` / `maxItems` | 默认值是枚举成员（按类型严格比较），字符串长度 / 正则、数组长度满足约束 |
| R4 自证下限（ADR 0165） | 契约 | default ≥ 40、带 type ≥ 40、带约束 ≥ 35、带区间 ≥ 30、带枚举 ≥ 2、query ≥ 30、components.schemas ≥ 5 |

文件缺失 / YAML 解析失败 / 不支持的 type 或约束形状 / 低于下限退出码 2，违反约束退出码 1。
首跑零既有漂移（48 处 default / 48 带 type / 47 带约束 / 45 带数值区间 / 2 带枚举 / 41 query /
7 components.schemas）。类型不符且同一 schema 带区间时只按 R1 报红，不升级为解析退化。

### API 文档端点说明里的审计动作与后端实际记录一致（ADR 0228）

第 71 个脚本 `check_api_doc_audit_actions.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_api_doc_audit_actions.py
```

`docs/api.md` 端点表的「说明」列手写着「写审计 `PAYMENT_CLOSE`」「写 `PLAN_REPRICE`」这类
审计动作承诺；后端控制器里实际 `auditRecorder.record(..., AuditAction.X, ...)` 记录的是另一份事实。
动作名写错一个字母或换成另一个合法动作，M114 的三方枚举守卫与 M147 的留痕守卫都不会发现。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 端点表逐行 | 控制台映射的 `auditRecorder.record` 实参 | 说明里的动作声明集合（`写` / `写审计` 后接反引号动作名）等于该端点实际记录集合，漏写 / 多写 / 写错都报 |
| R2 全篇声明可溯源 | `AuditAction` 枚举 | `docs/api.md` 全文每处声明里的动作名必须是枚举常量 |
| R3 自证下限（ADR 0165） | docs / 代码 | 端点行 ≥ 60、匹配控制台映射 ≥ 30、带动作端点 ≥ 12、表格声明 ≥ 12、全篇声明 ≥ 18、枚举报 ≥ 30、控制台映射 ≥ 80 |

解析器复用 `check_api_doc_contract.norm`、`check_console_tenant_scope.read_endpoints`、
`check_console_write_audit.record_actions` 与 `check_audit_actions.enum_constants`。解析退化 / 低于
下限退出码 2，声明与代码不一致退出码 1。首跑抓到 7 处既有漂移（已补）：`POST /api/console/plans`
缺 `PLAN_CREATE`、归档缺 `PLAN_ARCHIVE`、退款重放缺 `REFUND_REPLAY`、工单批量处理缺
`RECON_TICKET_RESOLVE`、批次重跑缺 `RECON_BATCH_RERUN`、手动重扣缺 `CHARGE_RETRY`、手动回查缺
`CHARGE_RECOVER`；补后 69 行端点 / 37 个匹配控制台映射 / 15 个带动作端点 / 15 条表格声明 /
21 处全篇声明 / 46 个 AuditAction 枚举 / 104 个控制台映射，全部一致。

### 用户文档里的环境变量名对得上 yml 占位符（ADR 0227）

第 70 个脚本 `check_docs_env_names.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_docs_env_names.py
```

`README.md`、`docs/*.md` 里的 `YICHEN_*` / `STRIPE_*` 是部署与排障时照抄的名字；Spring 对拼错、
yml 里根本没有的占位符既不报错也不告警，只会当它不存在、继续用默认值。ADR 0182 / 0211 / 0212 各守
README、quickstart 与 compose 的一处，其余用户文档里的 ENV 名没有守卫。

| 判定 | 来源 | 必须一致的对象 |
|---|---|---|
| R1 文档 → yml | `application.yml` 的 `${ENV:...}` 占位符 | 每个 `YICHEN_*` / `STRIPE_*` token 必须命中 |
| R2 反例豁免 | `docs/operations.md` 第 719 行的故意拼错反例 | 该反例恰好出现 1 次；重名或消失都报红 |
| R3 自证下限（ADR 0165） | 用户文档 / yml | 含 ENV 文档 ≥ 5、出现 ≥ 80、唯一名 ≥ 30、yml 占位符 ≥ 60 |

扫描范围是 `README.md` 与 `docs/*.md`（`docs/adr/`、`CHANGELOG.md` 是历史记录不扫）。解析退化 /
缺失文件 / 低于下限退出码 2；名称不在 yml 占位符里、反例次数不对退出码 1。首跑零既有漂移
（6 个文件 / 104 处 / 35 个唯一名，含 1 个反例豁免 / 92 个 yml 占位符）。

### README 使用说明里的默认值对得上 yml（ADR 0245）

第 55 个脚本 `check_readme_examples.py`，CI 的 docs job 里运行，R6 校验 README 使用章节里的
默认值：

```bash
python3 scripts/check_readme_examples.py
```

README「## 开发」到「## 发布」之间是部署与排障时照抄的操作说明，手写着数值 `export` 样例、
`ENV`（默认 N）断言、请求体 1 MiB 文案与默认开关 / 默认 `fake` 渠道措辞；ADR 0227 只守 ENV
名字、ADR 0201 只守本文件配置参考表、ADR 0222 / 0225 只守 `docs/api.md`。改 yml 默认值后
README 仍教人照抄旧值，而任何构建都不会失败。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| R6a 数值 export | `application.yml` 的 `${ENV:默认}` | 使用区间内 `export YICHEN_*/STRIPE_*=数字` 的数值必须等于该 ENV 默认值（当前 6 处） |
| R6b ENV 默认断言 | 同上 | 反引号 ENV 后「默认 N」的 N 必须等于该 ENV 默认值（当前 3 处） |
| R6c 请求体 MiB | `yichen.security.max-request-body-bytes` 的 yml 默认值 | 使用区间内每个「默认 … N MiB」按字节换算后相等（当前 2 处） |
| R6d 措辞默认 | `yichen.rate-limit.enabled` / `yichen.dev-endpoints-enabled` / `yichen.gateway` | 「限流默认开启/关闭」「演示接口 /api/dev/... 默认开启/关闭」映射布尔、三处默认渠道措辞捕获值均相等；锚点各恰好 1 次（当前 5 条） |
| R6e 自证下限（ADR 0165） | README / yml | 数值 export ≥ 6、ENV 默认断言 ≥ 3、MiB ≥ 2、措辞默认 ≥ 5；低于下限 exit 2，不一致 exit 1 |

只扫描「## 开发」到「## 发布」之间的使用说明；Roadmap 与里程碑是历史叙述，不纳入。
`application.yml` 的叶子键与占位符有效默认值复用 `check_config_defaults.py` 的解析。
首跑零既有漂移（6 + 3 + 2 + 5 = 16 处默认值）；21 段反向验证（基线 + V1–V16 变异 + V17–V20
正对照 + 复位）全通过。

### SDK 默认参数对得上 Javadoc 与文档（ADR 0246）

脚本 `check_sdk_protocol.py`，CI 的 console job 里运行，R4 校验 SDK 默认参数：

```bash
python3 scripts/check_sdk_protocol.py
```

`YichenPayClient.Builder` 的请求超时 10 秒 / 最大重试 2 次 / 退避基数 200 毫秒只在字段初始化
定义一次，但 Javadoc、`docs/sdk.md`（`maxRetries` 默认 2、退避 `200ms × 次数`）与 README
（默认重试 2 次）各自手抄；改字段初始化不会让编译或测试失败，ADR 0183 的同一脚本只守端点与
协议字面量。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| R4a Builder 字段 ↔ Javadoc | `YichenPayClient.Builder` 三个字段初始化 | Javadoc「默认 10 秒 / 2 次 / 200 毫秒」；Duration 统一换算毫秒，各恰好 1 处 |
| R4b docs/sdk.md | `maxRetries` / `retryBackoff` 字段初始化 | 「按 `maxRetries`（默认 N）」「退避为 `N ms × 次数`」各恰好 1 处且数值相等 |
| R4c README | `maxRetries` 字段初始化 | 「网络异常与 5xx 默认重试 N 次」恰好 1 处且相等 |
| R4d 自证下限（ADR 0165） | 代码 / 文档 | Builder 默认字段 ≥ 3、文档默认声明 ≥ 3；锚点 0 处或多处、字段解析不到 exit 2，值不一致 exit 1 |

`requestTimeout` 只有 Javadoc 声明不强行补文档；Webhook 示例 `Duration.ofMinutes(5)` 是调用方
参数不纳入。首跑零既有漂移（9 处）；19 段反向验证（基线 + V1–V14 变异 + P1–P4 正对照 + 复位）
全通过。

### 安全审计报告里的默认值对得上 yml（ADR 0247）

脚本 `check_config_defaults.py`，CI 的 console job 里运行，R7 校验安全审计报告复述的安全默认值：

```bash
python3 scripts/check_config_defaults.py
```

`docs/security-audit.md` 在结论、已修复项与待办风险表里手抄着多组安全默认值（调试端点默认关闭、
请求体 1 MiB、Outbox 保留策略、会话 Secure / 超时、登录失败限制）；它们与 `application.yml`
默认值是两份独立事实，改配置后审计报告仍写旧值，安全评审会按过时口径判断风险。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| R7a 调试端点 | `yichen.dev-endpoints-enabled` | 审计「默认 `false`」等于 yml 默认值 |
| R7b 请求体上限 | `yichen.security.max-request-body-bytes` | 审计两处「默认 N MiB」按字节换算后相等（支持 `1` / `1.0`） |
| R7c Outbox 保留 | `yichen.webhook.cleanup-interval-ms` 与三个 `*-retention-days` | 审计「默认每小时清理一次」等于 3600000ms；SENT 7 天 / DEAD 30 天 / PENDING 30 天逐项相等 |
| R7d 会话安全 | `server.servlet.session.timeout`、`server.servlet.session.cookie.secure` | 审计「超时默认 N 分钟」按秒比较（`30m` ↔ `1800s` 等价）、Secure 默认开启/关闭映射布尔相等 |
| R7e 登录失败限制 | `yichen.console-login-limit.max-failures`、`window-seconds` | 审计「默认 N 次 / M 分钟」逐项相等（窗口按秒换算） |
| R7f 自证下限（ADR 0165） | 审计 / yml | 共核对 ≥ 11 处默认值；锚点 0 处或多处、文件缺失或低于下限 exit 2，值不一致 exit 1 |

只覆盖现行审计报告里的安全默认值承诺，不追改「app 模块 46 个测试」这类历史验证数字；
会话的 `SameSite=Lax` / `HttpOnly` / CSRF 装配文案由 ADR 0249 的 R8 接管。审计报告只写「默认空配置」而无数字的
Actuator 密钥行为也不做布尔映射。首跑零既有漂移（11 处）；23 段反向验证（基线 + V1–V20 变异 +
P1–P2 等价正对照 + 复位）全通过。

### 控制器响应 record 与契约 schema 全量配对（ADR 0252）

第 81 个脚本 `check_controller_response_shapes.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_controller_response_shapes.py
```

M203 只把 `ConsoleViews.java` 的 117 个控制台视图 record 与契约配对了；控制台包之外还有开放
API、对账、计费、套餐控制器直接返回的 20 个 service record（`PaymentApplicationService.PaymentDetail`、
`ReconciliationService.BatchDetail` / `RerunResult` / `BatchResolveResult`、`PlanDetail` /
`PaymentMethodDetail` / `ImportResult` / `MigrationResult` 等）。它们不在 `ConsoleViews.java`
里，`OpenApiContractTest` 只看路径与方法、前端类型守卫只看 TS ↔ 契约，后端多字段 / 改名时全绿。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 登记完备 | 从 24 个 `*Controller.java` 的 136 个映射方法返回类型出发，递归展开响应 record 闭包（20 个 record）；闭包内全部配对契约 schema（同名自动 + 7 组 `ALIASES` 逐条写理由）；返回叶类型找不到 `app` record 也报红 | 新增 controller 返回一个未配对 record、或返回类型改名后守卫静默略过 |
| R2 字段名双向 | record 不得多出 schema 没有的字段；schema 的 required 字段不得缺席；契约可选字段允许列表投影缺席 | 后端多返回字段（如 `ReconTicket.resolvedBy` / `resolvedAt`）而契约查不到 |
| R3 标量类型映射 | 复用 `check_console_view_shapes.py` 的 `is_scalar` / `expected_java`：string / date-time / date / integer（int32、int64、无 format）/ boolean / 字符串枚举 `$ref` 逐字段对 Java 类型族 | record 类型与契约不一致，反序列化静默变 0 / 空 |
| R4 基本类型必填 | `long` / `int` / `boolean` 字段必须在 required；`Long` / `Integer` / `Boolean` 可空可不进 | 契约把必返字段写成可选、或漏写 required |
| R5 自证下限（ADR 0165） | 控制器 ≥ 20（24）、映射方法 ≥ 120（136）、record ≥ 18（20）、字段 ≥ 150（169）、标量 ≥ 140（158）；低于下限或解析失败 exit 2 | 解析器没咬住时「0 个响应全合规」 |

首跑挖出 2 处真实缺口：`ReconciliationService.ReconTicket` 后端一直返回 `resolvedBy` /
`resolvedAt`（OPEN 工单为 null），`docs/openapi.yaml` 与前端 `types.ts` 的 `ReconTicket` 都没写；
已补成可选可空字段。修完基线零漂移，输出「20 组 / 169 个字段（158 个标量逐字段比类型）」；
基线 + 复位 + 18 组变异 / 正对照反向验证全部符合预期（字段改名 / required 缺失 / 整数族 /
date-time / date / 未配对 record / 别名断链 / 同名 record 冲突 / 返回类型无定义 / 下限退化 /
可选字段缺席放行）。

### 控制台前端字段类型形状与契约一致（ADR 0257）

第 85 个脚本 `check_console_type_shapes.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_console_type_shapes.py
```

M103 / ADR 0151 守住了 `types.ts` 与契约的字段名（120 对 / 849 个字段），M109 / ADR 0157
（M208 / ADR 0256 扩到别名）守住了 `required` / `nullable` ↔ `?` / `| null`，M119 / ADR 0167
只守同名结构 inline 字面量联合的取值集合；但字段类型形状仍是两处手抄：契约 `integer` 前端写
`string`、`array` 写成单对象或换元素类型、对象引用换另一个已有 interface、契约 `nullable` 与前端
`| null` 反向、命名类型别名 `LedgerIntegrityIssue` 展开后与 inline `enum` 不一致，TS 编译、mock
单测、lint、build、`OpenApiContractTest` 与既有守卫都不会红。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 配对单一来源 | 直接读取 M103 `check_console_types_contract.ALIASES`：同名 81 + 显式别名 28 组 39 对，共 120 对；别名逐项反证 interface 存在 / 目标 schema 存在 / 不与同名撞车 / 不重复；配对表失效或低于下限 exit 2 | 改名的响应结构形状变成盲区，或别名单悄悄失效 |
| R2 标量映射 | TS `string` ↔ 契约 `string`（含 enum 字段与字符串枚举 `$ref`，允许写更宽的 `string`）；TS `number` ↔ 契约 `integer` / `number`；TS `boolean` ↔ 契约 `boolean` | 金额 / 计数 / 布尔真机比较静默失效 |
| R3 字面量域 | TS 字面量联合（含 `export type` 命名类型别名展开）与契约字段 `enum` 取值集合相等，报错列出多 / 少的字面量；契约普通 string 不接受字面量收窄 | 枚举多一个 / 少一个字面量，分支静默走不到或拼错 |
| R4 对象与数组 | 对象引用 ↔ 契约 `$ref`（或单 `$ref` 的 `allOf` 可空包装），别名目标按同一张 `ALIASES` 解析；TS `T[]` / `Array<T>` ↔ 契约 `type: array` 且必须有 `items`，元素递归核对对象引用 / 标量 / 字符串枚举 `$ref` | 字段指向另一个结构、数组/单对象错配、元素换成另一个 record |
| R5 可空性 | 契约 `nullable: true` 与 TS `| null` 双向一致；字段可缺性由 M208 负责 | 前端多写 `| null` 或契约漏 `nullable`，真机 null 分支 / `TypeError` |
| R6 泛型接口 | `PageResult<T>.items: T[]` ↔ 12 个 `XxxPage`：允许类型参数作为元素，但契约 `items` 必须是 `$ref` 对象 schema；数组形态与可空性照常核对 | 分页接口的 `items` 换成标量或其他结构 |
| R7 自证下限（ADR 0165） | schema ≥ 100、interface ≥ 80、同名 ≥ 70、配对 ≥ 110（120）、别名 ≥ 30（39）、字段 ≥ 800（849）、标量 ≥ 700（739）、数组 ≥ 40（50）、对象引用 ≥ 25（32）、字面量 ≥ 20（28）、nullable ≥ 100（155）、命名类型别名 ≥ 2（2）；低于下限 / 解析失败 / 配对表失效 exit 2，不一致 exit 1 | 解析器没咬住时「0 个字段全合规」 |

首跑抓到 2 处真实漂移：`LedgerIntegrityFinding.merchantId` 契约漏 `nullable: true`（描述写
孤儿凭证为 null、TS 写 `merchantId?: string | null`），已给契约补 `nullable: true`；
`PlanPriceMigrationBatch.merchantId` 在数据库迁移里是 `NOT NULL`、Java record 非空，契约
`required` 漏写且 TS 写成 `merchantId?: string | null`，已给契约补 required、TS 改为
`merchantId: string`（M208 必填字段数因此 684→685）。`LedgerIntegrityIssue` 两个字段使用命名
类型别名，展开后 7 个字面量与契约 inline enum 一致。修完基线输出「120 对（81 同名 + 39 别名），
849 个字段：标量 739 / 字面量 28 / 对象引用 32 / 数组 50（含泛型数组 12），可空字段 155」；
基线 + 复位 + 17 组变异 + 11 组退化 + 4 组正对照共 34 项反向验证全部符合预期。

> M210（ADR 0258）补齐 `OpenPaymentDetail` 后，M103 / M208 / 本脚本的当前实测数字随之为：同名 82 /
> interface 125 / 字段 859 / 未配对 schema 36；M208 为 121 对 / 694 必填字段 / 17 个 required+nullable；
> 本脚本为 121 对 / 859 字段（标量 749 / 字面量 28 / 对象引用 32 / 数组 50 含泛型 12）/ nullable 157。
> 上文为 M209 交付时的历史快照。

### 控制台写操作前端请求体字段类型与契约一致（ADR 0259）

第 87 个脚本 `check_console_request_types.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_console_request_types.py
```

M152 / ADR 0152 的 `check_console_request_fields.py` 只守住控制台写操作请求体的字段名集合与数组
形态，M206 / ADR 0254 只核对后端 `@RequestBody` record 的标量类型与必填，M208 / M209 只覆盖 M103
配对的响应 interface，M210 只覆盖 `console.ts` 的响应泛型；前端输入 interface、函数形参内联对象
与调用点对象字面量里每个字段允许什么类型、哪些必填仍是无人核对的第三处手抄：契约 `integer` 前端
写 `string`、契约 `string enum` 前端写宽 `string` 或联合里多一个非法值、契约必填前端写成可选
`field?: T` 或可选形参、契约不可空前端写成 `T | null`、契约数组元素换成另一类型、前端请求体多出
契约没有的字段，TS 编译、mock 单测、lint、build、`OpenApiContractTest` 与既有守卫都不会红。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 写操作与字段来源 | 按 `^export async function` 切块，重解析 `http.post/put/patch/delete` 第二个实参；`null` / `undefined` / 缺省视为无体跳过；路径归一化 `${...}` 与契约 `{...}` 后拼 `http.ts` 的 `baseURL`，按「方法 + 归一化路径」定位契约操作。前端字段来源覆盖命名输入 interface（`CreatePlanInput` 等 9 个）、形参内联对象（`createMerchant` / `updateMerchantWebhook` / `createUser`）、调用点对象字面量（shorthand 与显式键都回溯形参类型与 `?`）与 `StatementImportInput[]` 数组元素；展开运算符 / 未知形态 / 非标识符实参 exit 2 | 只改前端输入类型不改契约、组件或调用方仍能编译通过；解析器漏咬却被当成合规 |
| R2 契约 requestBody | 严格 `application/json` 单一媒体；schema 为 `$ref` 对象或 `type: array` + `items.$ref`；复用 M209 `check_console_type_shapes` 的 `ts_shape` / `contract_shape` / 命名类型别名展开，不复制第二套 TS 类型解析；操作/路径找不到、requestBody 缺 schema、其他形态显式报红 | 契约换了请求体 schema 或数组形态而前端输入类型仍写旧形状 |
| R3 字段级核对 | 方向「前端可提交类型 ⊆ 契约接受」：契约 `required` 字段前端不得可选或缺失；前端允许 `null` 而契约 `nullable` 非 true 报红（契约可空而前端不接受 null 不报红）；标量族同族；契约 enum 时前端字面量联合必须为子集、写宽 `string` 报红（契约普通 string 时前端更窄字面量合法）；数组递归核对元素类型；前端多出契约没有的字段报红；契约 `requestBody` 必填而整包形参可选报红；前端更严格（契约可选而前端必填）不报红 | 枚举写成宽 string、可空方向放开、必填被写成可选、数组元素换类型全绿，真机提交时后端 400 或静默丢字段 |
| R4 自证下限（ADR 0165） | 契约 schema ≥ 150（157）、`types.ts` interface ≥ 120（125）、命名类型别名 ≥ 2（3）、导出异步函数 ≥ 95（102）、带请求体写操作 ≥ 24（25）、字段 ≥ 55（64）、标量字段 ≥ 40（62）、数组字段 ≥ 1（2）、契约 enum 检查 ≥ 4（5）；低于下限 / YAML 或 TS 解析失败 / 请求体形态无法解析 exit 2，不一致 exit 1 | 解析器没咬住时「0 个字段全合规」 |

首跑抓到 2 处同源真实漂移：`POST /api/console/payments/{orderNo}/manual-review` 与
`POST /api/console/refunds/{refundNo}/manual-review` 共用的 `MarkManualReviewInput.conclusion` 前端
写成宽 `string`，契约 `MarkManualReviewRequest.conclusion` 是 4 值 enum（`x-enum-source:
domain:ManualReviewConclusion`）。修法：`types.ts` 新增 `ManualReviewConclusion` 命名类型别名（4 值
字面量联合）并把字段收窄过去；`ManualReviewAction.vue` 的 `CONCLUSION_OPTIONS` 与 `conclusion` ref
同步按该 union 标注。其余 24 个带请求体写操作 / 64 个字段通过。修完基线输出「带请求体写操作 25 个 /
字段 64 个：标量 62 / 数组 2 / 契约 enum 字段 5 / 字面量联合 5」；基线 + 复位 + 10 组正对照 +
28 组变异 + 15 组退化共 55 项反向验证全部符合预期。

### 控制台 API 客户端响应类型与契约成功响应接线（ADR 0258）

第 86 个脚本 `check_console_response_types.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_console_response_types.py
```

M94 / ADR 0142 与 M99 / ADR 0147 只守 `console.ts` 调用的「方法 + 路径」命中契约，M140 / ADR 0188
只守分页 GET 的 `PageResult<X>` 元素，M103 / ADR 0151（M208 / M209 扩展）守的是 `types.ts` 里的
**类型定义**形状，M205 守后端控制器 ↔ 契约、M206 守请求体；但 `console.ts` 每个
`http.<method><T>` 的泛型 `T` 仍是脱离契约的第三处手抄：契约 200 换了一个 schema 前端泛型不改、
前端换错已有 interface、数组写成单对象或换元素、分页 `PageResult<X>` 装错 `X`、省略泛型让 axios
返回 `any`、204 误写泛型、CSV/ZIP 下载写错 `Blob`、契约 `$ref` 指到 M103 未配对 schema，TS 编译、
mock 单测、lint、build、`OpenApiContractTest` 与既有守卫都不会红。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 配对单一来源 | 读取 M103 `check_console_types_contract` 的同名 82 + 显式别名 28 组 39 对，共 121 对，构建 schema → TS 类型名反查表（`PageResult` 一对多对应 12 个 `*Page`）；别名逐项反证 interface / schema 存在、不与同名撞车、不重复登记、同一 schema 不得配多个前端类型；配对表失效或低于下限 exit 2 | 前端调用泛型到契约 schema 的反查表悄悄缺项或一对多别名失效 |
| R2 函数与调用归属 | 按 `^export async function` 切块，块内 0 个 `http` 调用允许、超过 1 个报红；解析方法、可选泛型（允许嵌套泛型与空白换行）、模板路径（`${...}` 归一化 `{}`）并拼 `http.ts` 的 `baseURL`，按「方法 + 归一化路径」查契约；不命中报红 | 一个函数里两个请求响应类型无法归属；路径 / 方法错配 |
| R3 成功响应分类 | 无 `content`（204）↔ 前端不得写泛型；单一非 JSON 媒体且 `{type: string, format: binary}` ↔ 泛型必须 `Blob`；JSON 对象 `$ref` ↔ 泛型必须是该 schema 反查到的 TS 类型（别名自动认出）；JSON 数组 `type: array` + `items.$ref` ↔ `X[]` / `Array<X>` 元素匹配；JSON 分页 `$ref` 到 `PageResult` Page 列表 ↔ `PageResult<X>`，`X` 匹配 `items.items.$ref` 元素；其他形态（inline object、多个 2xx、混合媒体、items 缺 `$ref` 等）显式报红 | 换 `$ref` / 换泛型 / 省略泛型 / 分页元素或下载类型写错全绿，页面拿到缺字段对象或 `any` |
| R4 自证下限（ADR 0165） | schema ≥ 150（157）、interface ≥ 120（125）、配对 ≥ 110（121）、显式别名 ≥ 30（39）、导出函数 ≥ 95（102）、http 调用 ≥ 95（102）、对象 ≥ 65（72）、数组 ≥ 8（10）、分页 ≥ 10（12）、下载 ≥ 4（5）、无响应体 ≥ 2（3）；低于下限 / 解析失败 / 配对表失效 exit 2，不一致 exit 1 | 解析器没咬住时「0 个调用全合规」 |

首跑抓到 1 处真实漂移：`POST /api/console/payments/{orderNo}/close` 契约 200 指向
`OpenPaymentDetail`（后端 `PaymentApplicationService.PaymentDetail`，不含 `merchantId` 与 `refunds`），
但 `console.ts` 的 `closePayment` 写的是 `http.post<ConsolePayment>`；`types.ts` 新增与契约同名字段
的 `OpenPaymentDetail`，`closePayment` 返回类型与调用泛型改为它，并从 M103 `UNPAIRED_SCHEMAS` 删除
超出预期的「控制台前端不消费」豁免。修完基线零漂移：102 个导出异步函数 / 102 个 http 调用（对象 72 /
数组 10 / 分页 12 / 下载 5 / 无响应体 3），响应类型按 M103 121 对反查（同名 82 + 别名 39）；
基线 + 复位 + 6 组正对照 + 26 组变异 + 20 组退化共 54 项反向验证全部符合预期。

第 84 个脚本 `check_nested_record_wiring.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_nested_record_wiring.py
```

M203 / M204 / M206 守住了 record 的顶层字段名、标量类型、基本类型必填与请求体形状，但对象字段与
数组字段只检查了「有没有」：`PaymentDetailView.refunds` 的 `List<RefundRow>` 换成
`List<PaymentRow>`、`RefundDetailView.payment` 的 `PaymentBrief` 换成 `LedgerBrief`、`allOf` 可空
包装的 `$ref` 换 schema、`List<String>` 改成 `List<Long>` 或契约 `items` 类型漂移，被引用的
record 各自仍能与自己的 schema 配对，所有既有守卫仍绿，但字段引用已经断线。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 配对闭包 | 根 record 取 M203 `ConsoleViews` 全量（117）+ M204 控制器响应闭包（20）+ M206 请求体根 record（33）并集，递归展开对象字段 / 数组元素引用到的 record；定义必须可唯一解析、且配对契约 schema；别名合并 M203 / M204 / M206 三张表，冲突 exit 2；基线 146 个 record | 嵌套 record 找不到定义、同名异种定义未限定、或没配对 schema 被静默跳过 |
| R2 对象字段 | Java record 字段 ↔ 契约字段 `$ref`（或单 `$ref` 的 `allOf` 可空包装）必须指向该 record 的 schema；Java 数组 / 标量对应契约对象、Java record 对应契约数组、契约用内联 object 或组合结构、引用目标不存在，都报红 | `payment` 换 `LedgerBrief`、`batch` 的 `$ref` 换另一张已有 schema、可空包装换引用 |
| R3 数组字段 | Java `List<T>` / `Set<T>` / `Collection<T>` / `T[]` ↔ 契约 `type: array` 且必须有 `items`；T 是 record 时 `items.$ref` 必须指向该 record schema；T 是标量时 `items` 类型 / format 必须匹配（String 允许字符串枚举 `$ref`）；Java 标量对应契约数组、嵌套泛型 / `Map` 等不支持元素、数组缺 items，都报红 | 数组元素换 record、`items.$ref` 换目标、`List<String>` 改 `List<Long>`、`items.type` 字符串改整数 |
| 自证下限（ADR 0165） | 配对 record ≥ 140（146）、非标量字段 ≥ 65（72）、对象字段 ≥ 28（32）、record 数组字段 ≥ 30（33）、标量数组字段 ≥ 6（7）；低于下限或解析失败 exit 2，差异 exit 1 | 解析器没咬住时「0 个非标量字段全合规」 |

首跑零既有漂移，基线输出「146 个 record / 72 个非标量字段（32 个对象、33 个 record 数组、
7 个标量数组）」，其中对象字段含 24 个直接 `$ref` 与 8 个 `allOf` 单 `$ref` 可空包装；基线 + 19 组
变异 + 5 组正对照 + 复位反向验证全部符合预期（24/24：对象 / 数组元素换 record、契约 `$ref` /
`items.$ref` / 可空包装换 schema、标量数组类型漂移、Java 形态反转、未定义 record、内联对象、
缺 items、缺失 schema、不支持嵌套泛型、五类下限退化、注释 / 泛型空白 / 限定名 / `allOf` 等价放行）。

### 契约必填与前端可选性覆盖显式别名（ADR 0256）

既有 `check_contract_required.py`（CI 的 docs job 里运行）已扩为覆盖显式别名：
```bash
python3 scripts/check_contract_required.py
```

M103 从 ADR 0186 起用 `ALIASES` 把 `ConsoleRefund → Refund`、`Plan → PlanDetail`、
`PaymentMethodDetail → SubscriptionPaymentMethod` 等改名结构纳入字段名比对，但 M109 的
required / nullable 守卫一直只取同名交集：别名配对上的 `required` / `nullable` ↔ 前端 `field?` /
`| null` 从未核对；整张响应 schema 没写 `required` 也被当成「不表态」放过。另外 `PaymentBrief`
的文档注释与 `export interface` 写在同一行，两个守卫的正则同时漏解析它。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 配对单一来源 | 同名结构（81）∪ 直接读取 M103 `check_console_types_contract.ALIASES` 的显式别名（28 组 / 39 对），共 120 对；别名逐项反证 interface 存在、目标 schema 存在、不与同名撞车、不重复；配对表失效或低于下限 exit 2 | 改名的响应结构变成「没人核对可选性」的盲区，或别名单悄悄失效却没红 |
| R2 响应 schema 必须声明 `required` | 配对到的契约响应 schema 缺少 `required` 列表直接报红，不再当不表态放过 | `SubscriptionPaymentMethod` 整张漏 `required` 却一直绿 |
| R3 可缺性双向核对 | `required` 且非 `nullable` ⇒ 前端必须 `field: T`；`required` 且 `nullable` ⇒ 必须 `field: T | null`（不可 `?`）；非 `required` ⇒ 必须可缺（`?` 或 `| null`）；报错带 `别名（契约 Schema）.field`；差异 exit 1 | 契约必填前端标可选 / 反过来可选当必填；必填可空被写成可选 |
| R4 解析器覆盖同行注释 | `IFACE` 正则允许 `/** ... */ export interface` 同行声明；`PaymentBrief` 注释拆行并删除 M103 里过时的 `PaymentBrief` 豁免（M103 同名 80→81、字段 840→849、未配对 schema 38→37） | 带注释的 interface 被漏解析后被错误豁免，字段无人核对 |
| 自证下限（ADR 0165） | schema ≥ 100、interface ≥ 80、同名结构 ≥ 70、配对结构 ≥ 110（120）、显式别名配对 ≥ 30（39）、声明 required 的配对 ≥ 110（120）；低于下限或配对表失效 exit 2，差异 exit 1 | 解析器没咬住时「0 对全合规」 |

首跑抓到 4 条真实不一致：`SubscriptionPaymentMethod` 整张漏 `required`（补
`id` / `subscriptionId` / `provider` / `status` / `createdAt` / `updatedAt` 六个非空字段）、
`Plan.merchantId` 契约必填非空而 TS 写 `merchantId?: string | null`（改为 `merchantId: string`）、
`Refund.required` 与 `RefundDetail.required` 漏 `merchantOrderNo`（补齐，与前端 `ConsoleRefund` /
`RefundOverview` 对齐）。修完基线输出「120 对（81 同名 + 39 别名），核对 685 个必填字段（M209
补 `PlanPriceMigrationBatch.merchantId` 后由 684 增至 685），其中
16 个 required+nullable 字段前端一律 `field: T | null`」；基线 + 11 组变异 + 4 组下限退化 +
2 组正对照 + 复位反向验证全部符合预期（19/19）。

### 请求体 record 与契约 requestBody 逐端点接线（ADR 0254）

第 83 个脚本 `check_request_body_shapes.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_request_body_shapes.py
```

M203 / M204 / M205 把响应侧守住了，请求侧只有 M152 的 `check_console_request_fields.py`：
只看 `/api/console` 前缀、只比字段名与数组 / 对象形态，不比标量类型、基本类型 required，也不比
`requestBody.required` 与 `@RequestBody(required = false)`；开放 API（支付、退款、订阅、套餐、
对账流水）的请求体没有逐端点守卫。改 `$ref` 成另一个已有 schema、改坏 record 字段类型、给
基本类型漏 required，或契约写必填而控制器收可选，构建与既有守卫都全绿。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 请求体端点双向相等 | 24 个 `*Controller.java` 的映射方法里带 `@RequestBody` 的端点与契约带 `requestBody` 的操作按「方法 + 归一化路径」一一对应（38 个）；多一个、少一个、重复映射、同方法多个 `@RequestBody` 都报红 | 控制器新增 / 漏写 `@RequestBody` 或契约漏声明请求体，没人发现 |
| R2a 原始报文白名单 | `String` 原始报文只允许显式登记的端点与媒体类型（`POST /api/notifications/{provider}` 的 JSON 与 form 两种），每个媒体 schema 必须 `{type: string}` | 新端点收原始报文未登记，或 schema 改错类型 |
| R2b 结构化请求体接线 | 媒体类型必须恰好 `application/json`；后端 record / `List<record>` ↔ 契约 `$ref` / 数组 `items.$ref` 的形态与 schema 一一对应（record 名不同走 M203 `ALIASES` + 2 组 `REQUEST_ALIASES`，冲突 exit 2）；限定名 / 同名歧义 / 找不到 record 直接报红 | 端点 `$ref` 接错、数组/单对象错配、record 改名后解析不到却静默略过 |
| R2c 字段、类型与必填 | 字段名双向相等；标量字段复用 M203 类型族逐字段比类型；数组字段要求 Java 容器；基本类型（`long` / `int` / `boolean`）必须在 schema `required` 里；`requestBody.required`（缺省 true）必须等于 `@RequestBody(required = false)` 推导值 | 字段改名 / 类型漂移 / 基本类型可选 / 契约与运行时对「省略 body」承诺相反 |
| R3 自证下限（ADR 0165） | 控制器 ≥ 20（24）、请求体操作 ≥ 35（38）、结构化 ≥ 34（37）、数组 ≥ 2（2）、原始报文 ≥ 1（1）、字段 ≥ 100（111）、标量 ≥ 95（109）；低于下限或解析失败 exit 2 | 解析器没咬住时「0 个请求体全合规」 |

首跑挖出 1 处真实缺口：`ConsoleSettlementController.reverse` 的契约
`POST /api/console/settlements/{batchId}/reverse` 声明 `requestBody.required: true`（`reason` 必填），
控制器却写 `@RequestBody(required = false)`；已去掉 `required = false` 对齐契约（服务层原因非空
校验保留，缺 body 由 Spring 返 400）。修完基线零漂移，输出「38 个请求体操作 / 24 个控制器
（37 个结构化含 2 个数组、1 个原始报文）/ 111 个字段（109 个标量逐字段比类型）」；基线 + 29 组
变异 + 5 组正对照 + 复位反向验证全部符合预期（36/36：必填标志、字段改名 / 增删、标量类型、
数组形态、端点 `$ref`、数组 items、媒体类型、原始报文 schema / 媒体、别名冲突、同名歧义、
不支持的请求体类型、双向多端点、下限退化、注解属性与限定名等价放行）。

### 操作成功响应 schema 与控制器返回类型逐端点接线（ADR 0253）

第 82 个脚本 `check_operation_response_schemas.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_operation_response_schemas.py
```

M204 把控制器返回 record 的字段与契约 schema 比对干净了，但没人检查「这个端点」的成功响应
指向哪个 schema：`OpenApiContractTest` 只看路径与方法、M203 / M204 只看 record ↔ schema 形状，
把某个 200 的 `$ref` 改成另一个已有 schema、换掉数组元素 / 分页元素，或把下载响应声明成
JSON，所有测试与静态守卫仍然全绿，而前端与 SDK 按契约拿到的形状全错。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 操作集合双向相等 | 24 个 `*Controller.java` 的映射注解与契约 `paths` 按「方法 + 归一化路径」一一对应（136 个操作）；多一个、少一个、重复映射都报红；每个操作恰好一个 2xx 成功响应 | 控制器新增 / 改路径未同步契约，或同一操作声明多个成功响应导致接线对象不唯一 |
| R2a 直接 record / 数组 / 分页 / 下载 / 无响应体逐类接线 | `void` 不得有响应体；`ResponseEntity<byte[]>` 恰好一种非 JSON 媒体类型且 `{type: string, format: binary}`；`List<T>` 为 JSON array 且 `items.$ref` 等于 T 的 schema；`PageResponse<T>` `$ref` 分页 schema 且 `properties.items.items.$ref` 等于 T 的 schema；直接返回 record 的 `$ref` 指向对应 schema（96 record / 15 数组 / 12 分页 / 5 下载 / 8 无响应体） | 端点响应指向另一个已有 schema、数组 / 分页换元素、下载声明成 JSON 或漏 `format: binary` |
| R2b 返回形态白名单 | 别名复用 M203 / M204 的 `ALIASES`（合并冲突直接解析失败）；不在五类形态里的返回类型（`String` / `Map` / `Optional` / `ResponseEntity<Void>` / `byte[]` 等）直接报红 | 新端点用了脚本不认识的返回形态，被静默跳过 |
| R3 自证下限（ADR 0165） | 控制器 ≥ 20（24）、操作 ≥ 120（136）、直接 record ≥ 85（96）、数组 ≥ 12（15）、分页 ≥ 10（12）、下载 ≥ 4（5）、无响应体 ≥ 6（8）；低于下限或解析失败 exit 2 | 解析器没咬住时「0 个操作全合规」 |

首跑挖出 1 处真实缺口：`GET /api/console/statements/{statementId}/export.csv` 的 200 `text/csv`
schema 只写 `{type: string}`，漏了 `format: binary`（同族另外 4 个下载端点都写了）；已补
`format: binary`。修完基线零漂移，输出「136 个操作 / 24 个控制器（96 个 record、15 个数组、
12 个分页、5 个下载、8 个无响应体）」；基线 + 23 组变异 + 4 组正对照 + 复位反向验证全部符合
预期（响应 `$ref` 错接 / 数组 items / 分页容器与元素 / 下载媒体类型与 format / void 响应体 /
0 个或 2 个 2xx / 双向多操作 / 五种返回类型变异 / 未知 schema / 别名绕开 / 路径漂移 / 下限退化 /
方法改名与注解属性写法正对照）。

### 控制台视图 record 与契约 schema 全量配对（ADR 0251）

第 30 个脚本 `check_console_view_shapes.py`（扩展口径，脚本总数不变），CI 的 console job 里运行：

```bash
python3 scripts/check_console_view_shapes.py
```

`ConsoleViews.java` 里 117 个 record 都是控制台响应的真实来源，但 ADR 0185 时期只比了
`RefundRow → Refund` 一组；其余 116 个改名 / 改类型时 `OpenApiContractTest`（只反射路径与方法）
和前端类型守卫（只看 TS ↔ 契约）都不看后端 record，构建全绿而契约与响应脱节。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 登记完备 | 117 个 record 全部配对：同名自动配，名字不同走 `ALIASES`（24 组）；新增未配对 record 立刻红 | 后端新增一个响应视图，契约里没这份结构却没人发现 |
| R2 字段名双向 | record 不得多出 schema 没有的字段；schema 的 required 字段不得缺席；契约可选字段允许列表投影缺席 | 后端改名 / 契约漏抄，调用方按契约拿不到值 |
| R3 标量类型映射 | string / date-time / date / integer（int32、int64、无 format）/ boolean / 字符串枚举 `$ref` 逐字段对 Java 类型族 | record 类型与契约不一致，反序列化静默变 0 / 空 |
| R4 基本类型必填 | `long` / `int` / `boolean` 字段必须在 required；`Long` / `Integer` / `Boolean` 可空可不进 | 契约把必返字段写成可选、或漏写 required |
| R5 自证下限（ADR 0165） | record ≥ 110（117）、字段 ≥ 650（723）、标量字段 ≥ 500（662），低于下限 exit 2 | 解析器没咬住时「0 个视图全合规」 |

首跑挖出 26 处契约缺口并已收口：`Subscription` 漏 5 个后端真实返回字段（periodUnit /
periodLength / periodAnchorDay / pendingPlanCode / pendingAmountMinor，前端 `Subscription`
同步补齐）；5 个月报 schema 漏 `required` 导致 21 个基本类型字段被写成可选（DriftView 一并补
required）。修完基线零漂移，输出「117 组 / 723 个字段（662 个标量逐字段比类型）」；基线 + 复位 +
17 组变异 / 正对照反向验证全部符合预期（缺字段 / 缺 required / 类型错配 / 未配对 record /
别名断链 / 契约属性清空 / 下限退化 / 可选字段缺席放行）。复合形状只判存在不比类型，别名逐条
写理由，不按字段集自动猜配对。

### 现行文档点名的验证测试类必须真实存在（ADR 0250）

第 80 个脚本 `check_doc_test_refs.py`，CI 的 docs job 里运行：

```bash
python3 scripts/check_doc_test_refs.py
```

`docs/security-audit.md`、`docs/operations.md`、`docs/api.md`、`docs/code-style.md` 与
`CONTRIBUTING.md` 用反引号点名具体测试类作为「已经验证」的证据（如
`ConsoleSessionSecurityIntegrationTest`、`OpenApiContractTest`）。测试类改名 / 拆分 / 删除后，
文档仍指着不存在的类，构建与静态守卫全绿，读者按名字找不到覆盖点。

| 判定 | 判据 | 静默失效的形状 |
|---|---|---|
| R1 引用存在 | 现行文档反引号里的 Java 测试类名（首字母大写，以 Test 结尾或以小写字母加 IT 结尾）必须在模块 `*/src/test/java/**/*.java` 有同名文件 | 测试改名或删除，文档仍把它当验证证据 |
| R2 扫描自证 | `src/test/java` 扫到测试类 ≥ 100（当前 170） | 测试根路径写错时扫到 0 个类，误报成「引用都正常」 |
| R3 自证下限（ADR 0165） | 扫描文档 ≥ 6 篇（当前 12）、引用 ≥ 8 处（当前 14）、唯一测试类 ≥ 8 个（当前 11） | 文档路径或正则退化后空真全绿；任一低于下限或读文件失败 exit 2，引用缺失 exit 1 |

范围只含现行文档：`README.md`（剔除 `## Roadmap` 到下一个 `## ` 之间的历史路线图）、
`CONTRIBUTING.md`、`SECURITY.md` 与 `docs/*.md`；`docs/adr/**`、`AGENTS.md`、`CHANGELOG.md`
是历史叙述不纳入，不逼着回改旧测试名。只认反引号包裹且首字母大写的类名，`CREDIT` / `DEBIT` /
`LIMIT` 这类全大写常量与正文纯文本不命中；同一测试类在多篇文档重复点名不算错。只判同名 `.java`
是否存在，不校验方法数量与执行情况。首跑零既有漂移（12 篇 / 16 处 / 11 个唯一测试类，全部命中
170 个测试类）；14 段反向验证（基线 + V1–V4 缺失 + D1 重复 + P1–P5 忽略 + T1–T2 解析退化 + 复位）
全通过。

### 会话 Cookie 加固声明对得上 yml 与 CSRF 装配（ADR 0249）

脚本 `check_config_defaults.py`，CI 的 console job 里运行，R8 校验安全审计报告的 Cookie 加固声明：

```bash
python3 scripts/check_config_defaults.py
```

`docs/security-audit.md` 的 M-6 写着会话 Cookie 显式 `HttpOnly`、`SameSite=Lax`，CSRF Cookie
复用同一组 `SameSite` / `Secure` 配置且保持 `HttpOnly=false`。这些事实分别落在
`application.yml` 与 `ConsoleSecurityConfig`（`@Value` 默认值、`withHttpOnlyFalse()`、
`csrfTokenRepository(cookieSameSite, cookieSecure)` 与 CookieCustomizer）两处；R7 只守
`Secure` 默认关闭与超时 30 分钟，`SameSite` / `HttpOnly` 与 CSRF 装配无人比对，改其中之一
审计报告与实现就会静默不一致。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| R8a 会话 Cookie HttpOnly | `server.servlet.session.cookie.http-only` | yml 必须为 `true`，且审计报告声明「会话 Cookie 显式 `HttpOnly`」 |
| R8b 会话 Cookie SameSite | `server.servlet.session.cookie.same-site` 的 yml 默认值 | 审计「`SameSite=Lax`」（支持 `Lax` / `Strict` / `None`）等于 yml 有效默认值 |
| R8c `@Value` SameSite 默认 | `ConsoleSecurityConfig` 的 `@Value("${...same-site:...}")` | 注解默认值等于 yml 有效默认值（该键不是 `yichen.*`，R2 看不到） |
| R8d `@Value` Secure 默认 | `ConsoleSecurityConfig` 的 `@Value("${...secure:...}")` | 注解默认值等于 yml 有效默认值 |
| R8e CSRF HttpOnly=false | `CookieCsrfTokenRepository.withHttpOnlyFalse()` | 代码恰好 1 处且审计报告写 CSRF `HttpOnly=false` |
| R8f CSRF 复用同一组配置 | `csrfTokenRepository(cookieSameSite, cookieSecure)` 与 `cookie.sameSite(cookieSameSite).secure(cookieSecure).path("/")` | 两处装配各恰好 1 次，且审计报告声明 CSRF 使用同一组 `SameSite` / `Secure` |
| R8g 自证下限（ADR 0165） | 审计 / yml / 代码 | 共核对 ≥ 6 处（R8a–R8f）；锚点缺失 / 重复 / 文件缺失 / 低于下限 exit 2，值不一致 exit 1 |

`SameSite` 取值不写死：审计、yml 默认值、`@Value` 默认值三处同时改成 `Strict` 或 `None` 仍通过。
首跑零既有漂移（6 处）；19 段反向验证（基线 + V1–V10 变异 + D1–D5 重复锚点 + P1–P2 等价正对照 +
V11 复位）全通过。

### README 运行时承诺对得上适配器和脚本（ADR 0248）

第 55 个脚本 `check_readme_examples.py`，CI 的 docs job 里运行，R7 校验 README 手抄的非 yml 常量：

```bash
python3 scripts/check_readme_examples.py
```

README 除了 yml 配置默认值，还复述着三组适配器 / 脚本里的运行时常量：Stripe 通知容忍窗口
（5 分钟）、冒烟健康检查上限（`HEALTH_TIMEOUT` 120 秒）与压测阈值（失败率 1% / p95 800 ms）。
它们不经过 `application.yml`，R6 与 `check_config_defaults.py` 都看不到；改代码常量后 README
仍写旧值，所有构建都不会失败。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| R7a Stripe 容忍窗口 | `StripePaymentGateway` 的 `new StripeSignatureVerifier(webhookSecret, Duration.ofSeconds(300))` | README「`Stripe-Signature` 验签，超过 N 分钟的通知会被拒绝」恰好 1 处；按秒比较，`300 秒` ↔ `5 分钟` / `ofMinutes(5)` 等价 |
| R7b 冒烟健康检查 | `scripts/smoke.sh` 的 `HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-120}"` | README「`HEALTH_TIMEOUT` 默认 N 秒」恰好 1 处且秒数相等 |
| R7c 压测阈值 | `scripts/load-test.js` 的 `http_req_failed: ['rate<0.01']` 与 `http_req_duration: ['p(95)<800']` | README「失败率低于 N%、p95 低于 M ms」恰好 1 处；`N / 100` 等于小数阈值，p95 毫秒数相等 |
| R7d 自证下限（ADR 0165） | README / 适配器 / 脚本 | README 3 个锚点、4 个取值；锚点 0 处或多处、来源文件缺失或解析不到、低于下限 exit 2，值不一致 exit 1 |

`HEALTH_TIMEOUT` 的说明在 README 的 M146 Roadmap 条目里，但句式是现在时描述当前脚本默认值，
且是 README 唯一写出该默认值的位置；不把 M146 其它历史验收数字纳入。`docs/api.md` 与
`docs/openapi.yaml` 没写具体容忍分钟数，不强行补文案。首跑零既有漂移（3 个锚点 / 4 个取值）；
20 段反向验证（基线 + V1–V16 变异 + P1–P3 等价正对照 + 复位）全通过。

### 契约 query 参数默认值与后端注解一致（ADR 0226）

第 69 个脚本 `check_query_param_defaults.py`，CI 的 console job 里运行：

```bash
python3 scripts/check_query_param_defaults.py
```

ADR 0159 的 `check_contract_query_params.py` 只守住 query 参数的**名字**与 `required`，不比对
`schema.default` 与后端 `@RequestParam(defaultValue = "...")`。契约写 20、后端写 50，或一边有一边
没写，都不会让任何构建失败；SDK 与第三方按契约估算每页条数，实际拿到的不是文档承诺的数。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| R1 契约 → 后端 | `docs/openapi.yaml` 的 `schema.default` | 同操作同参数必须有 `@RequestParam(defaultValue = "...")` 且值相等 |
| R2 后端 → 契约 | 后端 `@RequestParam(defaultValue = ...)` | 契约必须写 `schema.default` 且值相等 |
| R3 参数存在性 | 契约 query 参数 ↔ 后端 `@RequestParam` | 双向一致，缺失即报 |
| R4 自证下限（ADR 0165） | 契约 / 后端 | 参数 ≥ 100、带 query 参数的操作 ≥ 35、默认值配对 ≥ 35 |

复用 ADR 0159 的路径规范化与 `@RequestParam` 解析。默认值按标量归一化成字符串比较（布尔小写、
数值与字符串 `str`）；双方都无默认值不算不一致。解析退化 / 重复 key / 非标量默认值 / 低于下限退出码 2，
默认值不一致退出码 1。首跑零既有漂移（119 个参数 / 43 个操作 / 41 处默认值）。

### 发布坐标必须一致（ADR 0149）

一条发布链路把名字手抄四五遍，第七个脚本把它们钉在本仓库的 remote 上：

```
python3 scripts/check_release_coordinates.py
```

| 坐标 | 期望 |
|---|---|
| `Dockerfile` 的 `ARG APP_VERSION=` 默认值 | 等于根 `pom.xml` 的 `<version>`（本地 `compose --build` 不传 build-arg） |
| `release.yml` 的 build-args | 把标签解析出的版本传给 `APP_VERSION` |
| Release 资产名 | sdk 模块派生的 jar 名与 `shasum`、`files:` **两处**都一致 |
| 文档里的 `ghcr.io/…` | 等于 `ghcr.io/<origin 的 owner/repo>` |
| 文档里的 `github.com/…/yichen-pay` | owner 等于 origin 的 owner |
| `docs/sdk.md` 的 Maven 依赖示例 | `<groupId>` / `<artifactId>` / `<version>` 分别等于根 `pom.xml` 项目级 groupId、sdk 模块 artifactId 与根 pom version |

期望值来自 `git remote get-url origin`，与 `release.yml` 的 `GITHUB_REPOSITORY` 同源——这样仓库再改名时
「脚本跟着仓库走」，而不是脚本和文档一起错。首跑抓到两处真实缺陷：README 的镜像地址与 SECURITY.md 的
漏洞报告入口都写成 `rock/yichen-pay`（实际仓库是 `limengcanyu/yichen-pay`），已修。

排障：发布后发现镜像拉不到 / Release 资产 404，先跑这个脚本，再核对 GitHub 上仓库的实际全名。

M193（ADR 0241）在同一脚本新增第 6–8 项，校验 `mkdocs.yml` 四个字段、根 `pom.xml` 项目级 `<url>`
与 Issue 模板两条链接（元数据坐标见下节）。

M195（ADR 0243）在同一脚本新增第 9 项，校验 `docs/sdk.md` 的 `<dependency>` 示例块恰好 1 处，
块内 `<groupId>` / `<artifactId>` / `<version>` 各恰好 1 处且分别等于根 `pom.xml` 项目级 groupId、
`yichen-pay-sdk/pom.xml` 的模块 artifactId 与根 `pom.xml` 的 `<version>`；`MIN_SDK_DOC_FIELDS = 3`
为自证下限。`docs/openapi.yaml` 的 `info.version` 属契约版本元数据、发布流程不改它，不在本项
范围。

### 仓库与文档站元数据坐标必须与 remote 一致（ADR 0241）

ADR 0149 只扫文档，站点 / 构建 / Issue 模板元数据仍在手抄早期上游坐标：首跑抓到 7 处 stale——
`mkdocs.yml` 的 `site_url` / `repo_url` / `repo_name` / `edit_uri`、根 `pom.xml` 的 `<url>`、
`.github/ISSUE_TEMPLATE/config.yml` 的安全报告链接与文档站链接（`rock/yichen-pay`、`rock.github.io`、
`edit/master`；实际为 `limengcanyu/yichen-pay`、`limengcanyu.github.io`、`main`），已全部修正。

| 判定 | 单一来源 | 必须一致的对象 |
|---|---|---|
| 第 6 项文档站配置 | origin 的 `owner/repo` + `docs.yml` 唯一推送分支 | `mkdocs.yml` 的 `site_url` = `https://<owner>.github.io/<repo>/`、`repo_url` = `https://github.com/<owner>/<repo>`、`repo_name` = `<owner>/<repo>`、`edit_uri` = `edit/<branch>/docs/`；四个键各恰好 1 处 |
| 第 7 项根 POM 项目主页 | origin 的 `owner/repo` | 根 `pom.xml` 行首两空格的 `<url>` 恰好 1 处且等于 `https://github.com/<owner>/<repo>`（`<licenses>` 内 URL 不参与） |
| 第 8 项 Issue 模板入口 | origin 的 `owner/repo` | `.github/ISSUE_TEMPLATE/config.yml` 的 `/security/advisories/new` 链接恰好 1 处且指向本仓库，`.github.io/` 链接恰好 1 处且等于 Pages 地址 |
| 自证下限 | 元数据字段数 | 抽到的字段 ≥ 7（4 + 1 + 2）；`docs.yml` 的 `branches` 缺失 / 多条退出码 1 |

期望值来自 git remote 与 `docs.yml`，不写死 owner，也不依赖 CI 未必保留的 `refs/remotes/origin/HEAD`；
脚本仍 79 个（既有 `check_release_coordinates.py` 扩展，不新增）。排障：点文档站编辑 / 仓库按钮
404 或安全报告入口跳到别的仓库时，先跑 `python3 scripts/check_release_coordinates.py`。

## 配置参考（ADR 0201）

### 服务与会话

| 键 | 默认值 | 说明 |
|---|---|---|
| `server.port` | `8080` | 对外 HTTP 端口 |
| `server.servlet.session.timeout` | `30m` | 控制台会话空闲超时（ADR 0028） |
| `server.servlet.session.cookie.http-only` | `true` | 会话 Cookie 禁止 JS 读取，不要改 |
| `server.servlet.session.cookie.same-site` | `Lax` | 同站部署用 `Lax`；跨站前端需改 `None` 并同时开 `secure` |
| `server.servlet.session.cookie.secure` | `false` | 生产经 TLS 暴露时必须置 `true`，否则 Cookie 会走明文 |

### 数据源与 Actuator

| 键 | 默认值 | 说明 |
|---|---|---|
| `spring.datasource.url` | `jdbc:postgresql://localhost:5432/yichen` | 数据库连接串，容器里由 `DB_URL` 覆盖 |
| `spring.datasource.username` | `yichen` | 数据库用户 |
| `spring.datasource.password` | `yichen` | 数据库密码，生产必须由 `DB_PASSWORD` 注入 |
| `spring.flyway.enabled` | `true` | 启动时执行迁移；关掉它等于让表结构自己漂 |
| `management.endpoints.web.base-path` | `/actuator` | Actuator 对外前缀（ADR 0199）；改它必须同步 compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、`e2e.sh` |
| `management.endpoints.web.exposure.include` | `health,info,metrics,prometheus` | 暴露的端点集合；去掉 `prometheus` 会让告警里的指标全部消失 |
| `management.endpoint.health.show-details` | `never` | 健康检查不返回内部细节（匿名可达） |
| `management.metrics.tags.application` | `（引用 spring.application.name）` | 指标统一带的 `application` 标签，供 PromQL 过滤 |

### 渠道路由

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.gateway` | `fake` | 默认路由渠道；创建支付时优先走它（ADR 0002） |
| `yichen.gateways` | `fake` | 启用的渠道集合，逗号分隔；空则回退到 `gateway`，兼容旧配置 |
| `yichen.dev-endpoints-enabled` | `false` | 是否注册 `/api/dev` 演示端点（仅 `fake` 渠道下生效），生产必须关闭 |

### 定时任务触发时区

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.schedule.zone` | `Asia/Shanghai` | 所有 cron 任务共用的触发时区（ADR 0200），必须与 `Dockerfile` 的 `ENV TZ` 同值 |

### 安全

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.security.api-key` | `（空）` | 非空时保护支付、退款、对账与调试接口；渠道回调仍由适配器验签（ADR 0004） |
| `yichen.security.actuator-api-key` | `（空）` | 非空时保护除 health 外的 Actuator 端点，独立请求头 `X-Actuator-Key`（ADR 0006） |
| `yichen.security.max-request-body-bytes` | `1048576` | 所有接口的请求体上限（含 chunked）；`<=0` 关闭（ADR 0005） |

### 账本一致性巡检

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.ledger.integrity.enabled` | `false` | 是否启用后台定时巡检；关闭时控制台手动巡检仍可用 |
| `yichen.ledger.integrity.scan-limit` | `200` | 单次扫描条数上限（支付链与退款链各算），接口默认同值、上限 1000 |
| `yichen.ledger.integrity.alert-threshold` | `1` | 差异总数达到该值即告警；`1` 表示任何差异都告警 |
| `yichen.ledger.integrity.cron` | `0 40 4 * * ?` | 巡检 cron（每天 04:40），触发时区取 `yichen.schedule.zone` |

### 悬置支付单回查

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.payment.recover.enabled` | `false` | 是否启用后台悬置回查；关闭时控制台仍可手动回查（ADR 0115） |
| `yichen.payment.recover.cron` | `0 20 */2 * * ?` | 每两小时第 20 分回查「结果未知」的支付单 |
| `yichen.payment.recover.after-hours` | `24` | 安静期（小时）：支付单多久没有动静才算悬置 |
| `yichen.payment.recover.window-days` | `7` | 回查窗口（天）：超出后不再回查，只计入悬置量 |
| `yichen.payment.recover.batch-size` | `20` | 单批回查条数 |

### 结算闸门

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.settlement.require-clean-reconciliation` | `true` | 结算出账前是否硬拦未闭合的对账差异；置 `false` 才放行（ADR 0064） |

### 控制台

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.console.default-merchant-id` | `MRC-DEFAULT` | 开放 API 建单的默认归属商户，必须与 V7 迁移的默认商户一致 |
| `yichen.console.overview.manual-action-window-hours` | `24` | 运营总览的人工介入窗口（小时）：窗口内的人工动作计入效果回看 |
| `yichen.console.ledger.lock-timeout-ms` | `3000` | 控制台补账/红冲的语句级等锁上限（毫秒，ADR 0134）；`<=0` 退回数据库默认 |
| `yichen.console.admin.username` | `admin` | 平台管理员账号 |
| `yichen.console.admin.password` | `（空）` | 平台管理员密码；为空时跳过管理员初始化，生产由 `YICHEN_ADMIN_PASSWORD` 注入 |

### 登录失败限制

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.console-login-limit.enabled` | `true` | 是否按来源 IP 限制登录失败次数（ADR 0025） |
| `yichen.console-login-limit.max-failures` | `10` | 窗口内允许的最大失败次数，超限返回 429 |
| `yichen.console-login-limit.window-seconds` | `300` | 统计窗口（秒） |
| `yichen.console-login-limit.max-clients` | `10000` | 计数表容量上限，超出后清理空闲条目 |

### 审计日志保留

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.audit.retention.enabled` | `true` | 是否启用超期审计清理（ADR 0026） |
| `yichen.audit.retention.days` | `180` | 保留天数；`<=0` 永久保留 |
| `yichen.audit.retention.batch-size` | `1000` | 单批删除行数 |
| `yichen.audit.retention.max-batches` | `50` | 单次运行最大批次数 |
| `yichen.audit.retention.cron` | `0 30 3 * * ?` | 清理 cron（每天 03:30），触发时区取 `yichen.schedule.zone` |

### 限流

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.rate-limit.enabled` | `false` | 是否按来源 IP 限流（ADR 0005）；多实例全局限流仍由网关负责 |
| `yichen.rate-limit.requests-per-minute` | `120` | 单 IP 每分钟令牌数 |
| `yichen.rate-limit.max-clients` | `10000` | 令牌桶表容量上限 |
| `yichen.rate-limit.merchant-requests-per-minute` | `0` | 按商户维度的开放接口配额（ADR 0018），仅约束商户密钥；`<=0` 关闭，与 `enabled` 独立 |

### 订阅计费

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.billing.scheduler-enabled` | `false` | 计费类任务总开关；开启后推进账期、出账、逾期与扣款才会跑（ADR 0031） |
| `yichen.billing.cron` | `0 30 2 * * ?` | 账期推进与出账的 cron |
| `yichen.billing.overdue-cron` | `0 0 3 * * ?` | 账单逾期检查（与计费共用开关） |
| `yichen.billing.charge-cron` | `0 5 * * * *` | 自动扣款 cron（ADR 0033），每小时第 5 分钟 |
| `yichen.billing.charge-resolve-cron` | `0 */10 * * * *` | 「结果未知」扣款自动收口 cron（ADR 0035），每 10 分钟 |
| `yichen.billing.charge.batch-size` | `100` | 单批扣款条数 |
| `yichen.billing.charge.lead-seconds` | `86400` | 提前量（秒）：账单到期前多久开始尝试扣款 |
| `yichen.billing.charge.retry-delays-days` | `1,3,5,7` | 失败重试阶梯（天）；长度即重试次数，耗尽转 `PAST_DUE` |
| `yichen.billing.charge.resolve-after-seconds` | `600` | 支付单安静多久才视为「结果未知」并进入回查 |
| `yichen.billing.charge.resolve-window-seconds` | `86400` | 回查窗口（秒），对应 Stripe 幂等键有效期；超窗只回查不重放 |
| `yichen.billing.charge.resolve-batch-size` | `20` | 回查单批条数 |
| `yichen.billing.past-due.cron` | `0 30 4 * * ?` | 逾期宽限期收口 cron（ADR 0039） |
| `yichen.billing.past-due.grace-days` | `7` | 逾期宽限期（天）；`<=0` 只统计不取消 |
| `yichen.billing.past-due.batch-size` | `50` | 单批取消条数 |
| `yichen.billing.past-due.max-batches` | `20` | 单次运行最大批次数 |
| `yichen.billing.trial-expiry-cron` | `0 15 * * * *` | 试用到期收口 cron（ADR 0050），每小时第 15 分钟 |
| `yichen.billing.trial-grace-days` | `14` | 试用到期后的宽限天数；宽限期内仍未付清才转 `PAST_DUE` |
| `yichen.billing.zone` | `Asia/Shanghai` | 账期与业务日口径的时区（与触发时区是两件事，见 ADR 0200） |
| `yichen.billing.batch-size` | `100` | 账期推进的单批扫描条数 |
| `yichen.billing.max-batches` | `20` | 账期推进的单次运行最大批次数 |

### 对账

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.reconciliation.zone` | `Asia/Shanghai` | 业务日口径的时区（决定一笔钱算哪一天） |
| `yichen.reconciliation.provider` | `fake` | 对账使用的流水渠道，缺省与 `yichen.gateway` 一致 |
| `yichen.reconciliation.scheduler-enabled` | `false` | 是否启用自动调度；开启后按 cron 对前一业务日对账（ADR 0002） |
| `yichen.reconciliation.cron` | `0 30 1 * * ?` | 自动对账 cron（凌晨 1:30），触发时区取 `yichen.schedule.zone` |

### 退款

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.refund.processing-timeout-seconds` | `60` | `PROCESSING` 超过该秒数视为卡单，由补偿任务重放渠道 |
| `yichen.refund.recovery-batch-size` | `20` | 补偿任务单批条数 |
| `yichen.refund.recovery-interval-ms` | `60000` | 补偿任务执行间隔（毫秒） |
| `yichen.refund.recovery-initial-delay-ms` | `60000` | 补偿任务首次延迟（毫秒） |
| `yichen.refund.lock-timeout-ms` | `3000` | 退款结果回写的行锁等待上限（毫秒，ADR 0135）；`<=0` 退回数据库默认 |

### Webhook 与 Outbox

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.webhook.enabled` | `false` | 是否启用出站 Webhook 投递；关闭时事件堆在 `PENDING` |
| `yichen.webhook.endpoint` | `（空）` | 投递目标地址 |
| `yichen.webhook.secret` | `（空）` | HMAC-SHA256 签名密钥，验签见 SDK 的 `WebhookSignatureVerifier` |
| `yichen.webhook.poll-interval-ms` | `2000` | 投递轮询间隔（相对间隔，与时区无关） |
| `yichen.webhook.initial-delay-ms` | `2000` | 投递器首次延迟 |
| `yichen.webhook.max-attempts` | `5` | 单事件最大投递次数，超出置 `DEAD` |
| `yichen.webhook.batch-size` | `20` | 单批投递条数 |
| `yichen.webhook.timeout-seconds` | `5` | 单次投递的 HTTP 超时（秒） |
| `yichen.webhook.sending-timeout-seconds` | `300` | `SENDING` 超时回收阈值，防进程崩溃后事件永久卡住 |
| `yichen.webhook.base-backoff-seconds` | `30` | 指数退避的基数（秒） |
| `yichen.webhook.max-backoff-seconds` | `3600` | 指数退避的上限（秒） |
| `yichen.webhook.sent-retention-days` | `7` | `SENT` 事件保留天数；`<=0` 不清理该状态 |
| `yichen.webhook.dead-retention-days` | `30` | `DEAD` 事件保留天数 |
| `yichen.webhook.pending-retention-days` | `30` | `PENDING` 事件保留天数，防长期关闭时无限堆积 |
| `yichen.webhook.cleanup-interval-ms` | `3600000` | Outbox 清理任务间隔（毫秒） |
| `yichen.webhook.cleanup-initial-delay-ms` | `600000` | 清理任务首次延迟（毫秒） |
| `yichen.webhook.alert-pending-seconds` | `900` | 积压告警：最老 `PENDING` 等待秒数阈值；`<=0` 关闭该条件（ADR 0022） |
| `yichen.webhook.alert-dead-threshold` | `50` | 积压告警：`DEAD` 数量阈值 |
| `yichen.webhook.alert-interval-ms` | `60000` | 积压检查间隔（毫秒） |
| `yichen.webhook.alert-initial-delay-ms` | `30000` | 积压检查首次延迟（毫秒） |

### Stripe 适配器

| 键 | 默认值 | 说明 |
|---|---|---|
| `yichen.stripe.secret-key` | `（空）` | Stripe 密钥，由 `STRIPE_SECRET_KEY` 注入；为空时该渠道不可用 |
| `yichen.stripe.webhook-secret` | `（空）` | Stripe Webhook 验签密钥，由 `STRIPE_WEBHOOK_SECRET` 注入 |
| `yichen.stripe.base-url` | `https://api.stripe.com` | Stripe API 基地址，联调桩用的就是它 |

## 镜像冒烟：CI 真的把镜像起起来（ADR 0194）

`docker` job 的 `build-push-action` 构建出 `yichen-pay:ci`，Trivy 扫完漏洞之后，最后一步是
`bash scripts/smoke.sh`：起一个 PostgreSQL 容器 + 一个应用容器，等 `/actuator/health` 返回 `UP`，
再以 `BASE_URL` 指向该端口跑一遍 `scripts/e2e.sh`（29 项断言）。失败时先把 app 容器最后 200 行日志
打进 CI 日志，再无条件清理。

**为什么需要它**：构建成功不等于能启动。Flyway 在空库跑不通、`/actuator/health` 被改名、
非 root uid 对 jar 没权限、ENTRYPOINT 丢掉 `exec` 导致信号转发失效、`/api/dev` 因开关默认关闭而
不注册——这些都不会让「构建 + 漏洞扫描」变红，只有真的 `docker run` 一次才会暴露。

本地复跑（脚本不负责构建镜像）：

```bash
docker build -t yichen-pay:local .                 # 或任何已构建的镜像
APP_IMAGE=yichen-pay:local PORT=18080 bash scripts/smoke.sh
```

`PORT` 只改宿主端口（默认 8080），容器内始终 8080。脚本只创建/清理
`yichen-pay-smoke-{db,app,net}` 三个对象，清理一律按精确名，**不做全机级过滤**——本机可能同时跑着
别的仓库的容器。开局若发现同名残留（上一轮被 `kill` 留下的）会先按精确名清掉，孤儿容器不会累积。

`scripts/check_smoke_wiring.py`（第 37 个脚本）守住这条链：冒烟步骤必须排在构建之后、必须真的调用
e2e 且不吞它的退出码、不许 `continue-on-error`、清理不许出现全机级过滤、变量后紧跟中文必须写
`${VAR}`（`$APP_NAME）` 会让 bash 把全角字符的前半截当成变量名，`set -u` 下报 unbound variable，
清理函数中断、容器全留下）；R7 还核对现行文档里的断言条数——`README.md`「共 N 项检查」与本节的
「N 项断言」各恰好 1 次且等于 `scripts/e2e.sh` 实际断言数（ADR 0237）。

## 请求路径口径（ADR 0202）

`server.servlet.context-path` 决定应用挂在什么前缀下。它的默认值是空（直接挂在根上），所以「路径怎么看」
这件事在本地和测试里长期没有分叉；一旦运维把它设成 `/pay`（反代前面还有一层路径、或者多个服务共用域名），
**四个自研过滤器会在同一次改动里同时静默失效**：

| 判据 | 用 `getRequestURI()` 时看到的 | `ApiPaths` / `ActuatorPaths` 期望的 |
|---|---|---|
| 开放 API 鉴权（`ApiKeyFilter`） | `/pay/api/payments` | `/api/payments` |
| IP 限流（`RateLimitFilter`） | `/pay/api/payments` | `/api/payments` |
| 商户配额（`MerchantRateLimitFilter`） | `/pay/api/payments` | `/api/payments` |
| 运维密钥（`ActuatorSecurityFilter`） | `/pay/actuator/prometheus` | `/actuator/prometheus` |

`getRequestURI()` 返回**含 context-path** 的完整路径，而 Spring Security 的 `requestMatchers` 匹配的是
servletPath 域（不含）。自研过滤器是 `OncePerRequestFilter`，`shouldNotFilter` 判不中就返回 `true`
——**整个过滤器跳过**，不是「放行这一条」。再叠加两件事：`ConsoleSecurityConfig` 尾部是
`anyRequest().permitAll()`（`/api/**` 本来就不在 Security 管辖），Actuator 除 `/health` 外全靠
`ActuatorSecurityFilter`。结果是四道守卫一起消失，而构建、日志、指标、健康检查全绿。

实测（真实容器、`context-path=/pay`）：`/pay/api/payments` 无 Key 返回 **404**（鉴权跳过、请求进控制器查库，
404 看起来就是「这单不存在」）、`/pay/actuator/prometheus` 无密钥返回 **200**（含商户维度指标对外可读）。

现在的口径：**所有路径判定一律走 `RequestPaths.path(request)`**（`io.github.rock.yichen.pay.app.security`），
它把 context-path 剥掉后返回 servletPath 域的路径，与 Security matcher 同一域。

- 按**路径段**剥：`/payment/api` 不会被 `/pay` 剥成 `ment/api`。
- 去重复斜杠、去尾斜杠、空与非规范化输入回落 `/`。
- 不带该前缀时**原样返回**——判据自然判不中，宁可 401 / 404，绝不错放。

不用 `getServletPath()`：它的返回值取决于容器如何把 `DispatcherServlet` 映射到路径，是容器行为而不是规范
保证，换容器或换部署方式就可能变。

`application.yml` 里这个键是显式声明的（`${YICHEN_CONTEXT_PATH:}`，默认空），不存在「代码没看见这个键」的情况。
**它一旦非空，下面四处必须一起改**，否则健康检查、抓取、冒烟、e2e 会同时打错路径：

| 工件 | 内容 |
|---|---|
| `docker-compose.yml` | app 的 `healthcheck.test` 里 `localhost:8080<context-path>/actuator/health` |
| `deploy/observability/prometheus.yml` | `metrics_path: <context-path>/actuator/prometheus` |
| `scripts/smoke.sh` | `$BASE_URL<context-path>/actuator/health` |
| `scripts/e2e.sh` | `request GET <context-path>/actuator/health` |

`scripts/check_context_path.py`（第 45 个脚本）守六段，改错一处就红：

1. **口径单一**：`app/src/main` 下除 `RequestPaths` 外不得出现 `getRequestURI()` / `getServletPath()` 判路径。
2. **配置声明**：yml 必须有 `server.servlet.context-path`，且默认值为空（非空与第 3 段的期望值打架）。
3. **部署一致**：四个工件的路径必须等于 `context-path + base-path` 后接 `/health` 或 `/prometheus`
   （base-path 见 ADR 0199，两者叠加时前缀是拼接关系）。
4. **剥离点唯一**：`getContextPath()` 只允许出现在 `RequestPaths`（第二处剥离就必然出现两套规范化规则）。
5. **健康检查豁免同源**：`ActuatorSecurityFilter` 的 `isHealth(...)` 实参必须来自 `RequestPaths.path(...)`。
6. **自证计数**：过滤器 ≥ 4、`RequestPaths.path(` 调用 ≥ 4、裸 `getRequestURI()` 残留 0。

排障：应用挂在前缀下却出现「接口全都 404 / 指标能匿名读到」时，先跑 `check_context_path.py`；如果它绿而现象
还在，再看反代是否重写了路径（脚本看不到反代）。SDK 的 `baseUrl` 与控制台的 `baseURL` 是**调用方坐标**，
由使用方自己带上前缀，不在任何守卫范围。

## 控制台写入口的门禁归属（ADR 0204）

控制台的授权表是「一条条 matcher 从上往下匹配」的，末尾原来那条 `/api/console/**` → `authenticated()` 是
catch-all：**任何没被上文命中的控制台路径，登录即可访问**。对读接口这是正确默认值（商户范围由
`ConsoleSupport.tenantScope` 切片，ADR 0196 成对检查）；对**写接口**是最坏默认值——新增写端点只要忘了
写 matcher，它就自动对**所有登录用户**开放，构建全绿。今天 47 个写端点里有 10 个只靠这条兜底活着
（`auth/logout`、`payments/{orderNo}/recover`、套餐四件、结算确认 + 单份出单 + 单批快照、Webhook 死信重试），
它们恰好都该对商户开放，所以没人抱怨；机制本身不区分「该开放」与「不该开放」。

现在的结构是三段收口：

| 位置 | 规则 | 语义 |
|---|---|---|
| 精确规则区 | 各写端点自己的 matcher | 谁能写这一条，注释写明为什么对商户开放 |
| 读兜底 | `requestMatchers(HttpMethod.GET, "/api/console/**").authenticated()` + `HEAD` 同档 | 任何未声明的**读**路径，登录即可看 |
| 写兜底 | `requestMatchers("/api/console/**").denyAll()` | 任何未声明的**写**路径一律 403 |

失败方向因此翻过来：漏写 matcher 以前是「静默对所有人开放」，现在是 403（`accessDeniedHandler` 返回
`{"message":"无权访问"}`，前端拦截器立刻报错）。`HEAD` 与 `GET` 同档是因为它是读语义（Spring 把 HEAD 交给
GET handler）；不给它留缝隙的另一面是新增的非 GET 只读接口会 403，需要显式声明并写理由。

`scripts/check_console_write_guard.py`（第 47 个脚本）守六段，解析器直接 import `check_console_tenant_scope`
的 `read_endpoints` / `read_matchers` / `path_matches` / `gate_of`，两侧共用同一套 Java 解析：

1. **显式门禁**：每个写端点（POST/PUT/PATCH/DELETE）必须命中至少一条剔掉 catch-all 后仍活着（存活）的 matcher。
2. **公开写端点恰好一条**：白名单只有 `auth/login`，僵尸白名单报错。
3. **兜底结构**：必须存在 `GET` / `HEAD` 的 `authenticated()` 两条 + 一条无方法的 `denyAll()`。
4. **写 matcher 必活**：每条带写方法的 matcher 必须命中**同方法**的真实端点（抓「方法写成 GET」「路径拼错」）。
5. **精确度优先**：写端点被多条规则覆盖时，**路径段数最多**的那条决定门禁，最终门禁必须等于它的档位；
   同段数不同档位算歧义，也红。现有 12 个写端点被「精确 `authenticated`」与宽 `billing/**` 的 `hasRole`
   双重覆盖，语义完全由声明顺序决定——把宽规则上移一行，这 10 个商户自助动作立刻全变 403 而所有脚本仍绿。
6. **自证计数**：写端点 ≥ 45、显式命中 ≥ 45、写 matcher ≥ 30、`authenticated` 档 ≥ 25、管理员档 ≥ 15、
   matcher 总数 ≥ 50。

运行时证据是 `ConsoleWriteGuardIntegrationTest` 三例：`PATCH /api/console/overview`（控制器只有 GET）得到
**403 而不是 405**——403 说明停在授权层，405 说明权限层放行后到了方法匹配；`DELETE` 同路径同理；商户仍可
`POST /api/console/plans` 建本商户套餐（201），证明显式门禁没把商户自助弄成 403。

排障：控制台某动作突然 403 而菜单还在，先跑 `check_console_write_guard.py`——它绿说明 matcher 与端点对得上，
问题多半在「宽规则被挪到精确规则之前」或角色不对；它红时 R5 会直接指认是哪条规则按精确度胜出。

## 写入口的商户收口（ADR 0205）

上一节管的是「谁能进这条写入口」，这一节管「进来之后改的是不是自己商户的数据」。两者不能互相替代：
门禁写对了而归属没传给用例层，商户用户仍然能改他商户的订阅、账单、结算、套餐，构建全绿——
控制台集成测试几乎都用管理员账号，而管理员的 `tenantScope` 返回 `null`，切不切片结果完全一样。

归属判定的唯一入口是 `ConsoleSupport.tenantScope(user)`：

| 调用者 | 返回值 | 语义 |
|---|---|---|
| 平台管理员 | `null` | 无租户限制（全平台） |
| 商户用户（已绑定商户） | 自己的商户号 | 只能看/写本商户 |
| 商户用户（未绑定商户） | 抛 403「账号未绑定商户」 | 账号配置问题，不是资源不存在 |

写入口按门禁分两档，要求相反：

| 档 | 典型入口 | 归属要求 |
|---|---|---|
| `AUTH` | 订阅 cancel/pause/resume、账单 void、支付关单、套餐四件、结算确认、Webhook 重试 | **必须**把 `tenantScope(user)` 传给用例层，或用 `ConsoleSupport.requireOwnedApiKey` 判资源归属；只有 `auth/logout` 在白名单（只动自己的会话） |
| `ADMIN` | 建商户/建用户、对账重跑、结算出账与冲红、密钥签发、账本红冲 | 管理员天然全平台，可以内联传 `null`；但**不得**用按登录商户判的 `requireOwnedApiKey`（那会把管理员锁在自己商户） |

越权与不存在必须不可区分，都是 404（`NoSuchElementException`，`ApiExceptionHandler` 统一映射）：
403 会告诉他商户「这个资源存在但你不能动」，本身是一次信息泄露。

`scripts/check_console_write_scope.py`（第 48 个脚本）六段：

1. **归属覆盖**：每个 `AUTH` 档写端点必须出现 `ConsoleSupport.tenantScope(` 或
   `ConsoleSupport.requireOwnedApiKey(`；顺手禁掉 `user.merchantId().equals(` 手写比对。
2. **反向成对**：`ADMIN` 档写端点不得出现 `requireOwnedApiKey(`；每个调用点必须落在 `AUTH` 档里。
3. **切片被消费**：`String scope = ConsoleSupport.tenantScope(user)` 的同名变量必须再被引用——
   切了片却把 `scope` 扔掉、写操作照样落到全平台，是最难看出来的一种（ADR 0196 R5 的写侧版）。
4. **单点实现**：`tenantScope` / `requireOwnedApiKey` / `requireKeyOwner` 的定义只允许在 `ConsoleSupport`。
5. **越权出口**：`requireOwnedApiKey` 必须抛 `NoSuchElementException`，不得抛
   `IllegalArgumentException` / `ResponseStatusException`，`ApiExceptionHandler` 必须映射 404。
6. **自证计数**：写端点 ≥ 45、`AUTH` 档 ≥ 25、需归属 ≥ 25、归属形态命中 ≥ 25、
   `requireOwnedApiKey` 调用 = 2、切片被消费 ≥ 20、matcher 总数 ≥ 50。

运行时证据是 `ConsoleWriteScopeIntegrationTest` 三例：商户 A 轮换商户 B 的密钥 → 404（越权与不存在
不可区分）、管理员轮换任一商户密钥 → 200（证明 `tenantScope` 返回 `null` 的放行没丢）、未绑定商户的
账号 → 403「账号未绑定商户」（收敛前这里是 404「API Key 不存在」，两处答案不一致）。

排障：商户报「我的操作 404 但资源明明存在」，先跑 `check_console_write_scope.py`——它绿说明入口都接了
集中判定，问题多半在用例层的 `BillingMerchantScope.requireOwned`（数据归属）或 `scope` 实参位置；
若商户报 403「账号未绑定商户」，那是 `app_user.merchant_id` 为空，补绑定即可。

## 里程碑清单的两份呈现（ADR 0206）

同一批里程碑有两份人工维护的清单：`AGENTS.md` 的「项目规划」表（每期一行、带 ADR 编号，是所有 AI 协作
工具的入口）与 `README.md` 的「Roadmap」列表（对外叙事、带子项）。表下面那句「README 中的 Roadmap 与本表
保持一致；有冲突时以本表为准」是**声明**，不是守卫——每期收尾要手工改五处，只有 `docs/adr/index.md`
有脚本（ADR 0150）。

| 每期要改的地方 | 守卫 |
|---|---|
| `AGENTS.md` 表行 | `check_milestone_tables.py` R1/R2/R3 |
| `AGENTS.md` 进度 bullet | 无（自由文本，只影响可读性） |
| `README.md` Roadmap 行 | `check_milestone_tables.py` R1 |
| `CHANGELOG.md` 条目 | `check_milestone_tables.py` R5（最近 30 期） |
| `docs/adr/index.md` 行 | `check_adr_index.py`（ADR 0150） |

实测漂移（构建、文档站、ADR 索引全绿时）：

- **M147「控制台每个写入口都必须留痕」只写进了 AGENTS 表，README Roadmap 没有这一行**——对外读者按
  README 读项目，会把这一期当成没做。
- AGENTS 表尾连续三期插入位置前移：`M154 → M157 → M156 → M155`。不影响任何判据，但审阅时同一段里
  「哪期更晚」会读反。
- 表行内 87 处 `ADR NNNN` 引用没有任何脚本核对是否指向存在的 ADR（`check_adr_index.py` 只扫 ADR 目录内
  的正文，不看这张表）。

`scripts/check_milestone_tables.py`（第 49 个脚本）六段：

1. **双向覆盖**：AGENTS 表编号集合 == README Roadmap 顶层编号集合，两个方向分别报差异。
2. **编号连续**：从 M0 起无缺口、无重复（漏行会让后续编号的「上一期」指向错误的里程碑）。
3. **行序升序**：AGENTS 表数据行按编号严格升序。README 不约束顺序——它按阶段分段，M0–M7 升序展开、
   M8 之后逐期倒序追加，顺序本身有叙事含义。
4. **ADR 溯源**：两侧出现的 `ADR NNNN` 必须在 `docs/adr/NNNN-*.md` 存在。
5. **CHANGELOG 覆盖最近 30 期**：编号最大的 30 个里程碑必须出现在 `CHANGELOG.md`；早期里程碑从未逐期
   记（从 M128 起才有条目），补写等于伪造历史，因此不追溯。
6. **自证计数**：AGENTS 行 ≥ 155、README 项 ≥ 155、交集 ≥ 155、`ADR NNNN` 引用 ≥ 60、最近期覆盖 = 30。

排障：`README` 里某一期看起来「没做」，先跑 `check_milestone_tables.py`——R1 会直接列出「只在 AGENTS 表
里/只在 README 里」的编号；它绿而文档站仍缺页，那是 `mkdocs.yml` 的 nav 没收录该 ADR（ADR 0150 只管索引）。

## 控制台按钮的状态集合（ADR 0207）

状态域有四处已经有人守：建表 `CHECK`（ADR 0174/0175）、后端 `ALLOWED` 白名单（ADR 0164）、契约 enum
（ADR 0168）、控制台状态标签（ADR 0155）。第五处是**按钮的 `v-if`**——「这个状态能不能做这个动作」的运营
入口，它由前端独立决定，与后端白名单是同一份事实的两次手写，而此前没有任何东西比对。

漂了有两种后果，都不会让构建红：

| 方向 | 现象 | 可见性 |
|---|---|---|
| 前端多给一个状态 | 运营点了按钮，后端抛 `IllegalStateTransitionException` → 400 | 用户看到报错，运维以为是数据坏了；e2e 只点「应该能点」的那一行 |
| 前端少给一个状态 | 该状态的行上没有按钮 | **完全静默**——点击本来就不存在，运营会以为「这个状态就是不能做这件事」 |

`scripts/check_console_button_states.py`（第 50 个脚本）五段：

1. **正向（R1）**：`HANDLERS` 声明要推进状态的每个按钮，可见状态集合必须是该迁移源集合的子集；
2. **完备（R1b）**：同一 `(枚举, 目标)` 的按钮可见集合**并集等于**源集合——少一个状态立即红；
3. **值域（R2）**：`.vue` 里每处 `.status === 'X'` / `!== 'X'` 的 `X` 必须落在已登记状态域里。拼错一个
   字母，`v-if` 恒假、按钮永不出现，类型检查与构建都不报；
4. **显式登记（R3）**：可见条件里出现 `.status` 的按钮必须要么进 `HANDLERS`、要么进 `NOT_TRANSITIONS`
   （不动状态的按钮逐条写理由），新按钮不许静默绕过；
5. **反证（R4）**：登记表的每条都必须真的命中一个按钮，`MANUAL` 的每条都必须被 `HANDLERS` 覆盖且真的在
   后端 `ALLOWED` 里——登记表自己失效也要红。

数据来源不新增词表：后端白名单读 `check_state_machine_doc.backend_allowed()`，状态域读
`check_status_labels.load_domains()`，按钮从 `.vue` 现扫。当前实测：154 个按钮 / 14 个状态推进按钮 /
13 条人工迁移 / 14 个不动状态按钮 / 54 处状态字面量 / 23 个已登记状态域。

排障：

- 某个状态的行上「没有想要的按钮」——先跑这个脚本，R1b 会直接报「该状态没有按钮能到达」；
- 某个按钮点了 400——R1 会报「多给状态 X」，改 `v-if` 或改后端白名单，两者必须同一期一起改；
- 新增了一个按状态显示的按钮——必须进 `HANDLERS`（推进状态）或 `NOT_TRANSITIONS`（不动状态 + 理由），
  否则 R3 红。

已知限制：只解析 `v-if` / `v-else-if` / 外层 `<template v-if>`，不覆盖 `v-show`、`:disabled`、`v-for`
生成的按钮；一个按钮承担两个方向（商户停用/恢复）不按集合判；角色门禁由 ADR 0158 守，不在这里。

## 定时任务的失败计数（ADR 0208）

14 个 `@Scheduled` 方法（9 个类）都写成 `try { runOnce(); } catch (RuntimeException ex) { log.warn(…); }`。
吞掉异常是对的——一个任务崩一次不能带倒其它任务（ADR 0163）——但**失败本身没有任何出口**：日志走
`ConsoleAppender`（容器里就是 stdout，由宿主机轮转决定留存），`up{job="yichen-pay"}` 与
`/actuator/health` 都还是绿的，`alerts.yml` 也没有一条盯「任务没跑成」。账本巡检连续失败两周，
面板上与「一切正常」长得一样。

| 指标 | 类型 | 含义 |
|---|---|---|
| `yichen_scheduled_failures_total` | Counter（label `task`） | 每个定时任务每轮抛异常的次数。**每涨一次就是一轮任务没跑成**，由 `YichenScheduledJobFailures` 盯住 |
| `yichen_scheduled_enabled` | Gauge | 定时任务这一轮是否会真的执行（按 `task` 标签：1 启用 / 0 装配但早退 / 序列缺失＝未装配；ADR 0210） |

标签用 `task` 而不是 `job`：`job` 是 Prometheus 抓取配置的标签，指标 label 守卫（ADR 0154）把它当外部
标签白名单跳过，用了就没人校验它是否真的注册在指标上。

14 个 task 名（与 14 个方法体里的字面量逐条对应）。

**默认部署只有 4 个任务真的在跑**（ADR 0210）：14 个里的 8 个被 `@ConditionalOnProperty` 关掉
（bean 都不存在）、2 个 bean 在但方法体第一句就 `return`。账本巡检、日终对账、订阅扣款、悬置回查
**默认都不跑**，而上面「定时任务失败」一块对它们永远是空的——空不是「跑得很顺」，是「没跑」。
要看当下装配了几个、几个会跑，看面板「定时任务：装配 / 启用（应装 14）」，或直接查：

```bash
curl -s -H "X-Actuator-Key: $YICHEN_ACTUATOR_API_KEY" http://localhost:8080/actuator/prometheus \
  | grep yichen_scheduled_enabled
```

| `task` | 默认 | 任务与触发时刻 | 失败没人知道的后果 |
|---|---|---|---|
| `ledger-integrity` | 早退 `yichen.ledger.integrity.enabled` | 账本一致性巡检（04:40） | 全账试算平衡没跑；`alerting` 停在上一轮的值，面板看着是干净的 |
| `reconciliation` | 不装配 `yichen.reconciliation.scheduler-enabled` | 日终对账（01:30） | 前一业务日没对账；「差异数为 0」与「压根没跑」在面板上长得一样 |
| `billing-advance` | 不装配 `yichen.billing.scheduler-enabled` | 订阅账期推进（02:30） | 到期订阅不推进、不出账 |
| `billing-charge` | 不装配 `yichen.billing.scheduler-enabled` | 自动扣款（每小时第 05 分） | 到期账单不扣，停在 `OPEN` |
| `charge-resolve` | 不装配 `yichen.billing.scheduler-enabled` | 扣款结果未知收口（每 10 分钟） | 未知扣款悬在 `PAYING`，永不收敛 |
| `invoice-overdue` | 不装配 `yichen.billing.scheduler-enabled` | 账单逾期检查（03:00） | 到期未付账单的订阅不置 `PAST_DUE` |
| `past-due-closure` | 不装配 `yichen.billing.scheduler-enabled` | 逾期宽限收口（04:30） | 过了宽限期的订阅不取消 |
| `trial-expiry` | 不装配 `yichen.billing.scheduler-enabled` | 试用到期（每小时第 15 分） | 试用不转到期 |
| `payment-recover` | 不装配 `yichen.payment.recover.enabled` | 悬置支付单回查（每 2 小时第 20 分） | 结果未知的支付单不重放、不回查 |
| `refund-recovery` | 跑 | 退款卡单重放（每 60 秒） | `PROCESSING` 退款永不收敛 |
| `webhook-delivery` | 早退 `yichen.webhook.enabled` | Outbox 投递（每 2 秒） | 商户收不到回调 |
| `webhook-backlog` | 跑 | 积压告警检查（每 60 秒） | **告警的检查器自己死了**：积压与死信都不会再叫醒人 |
| `outbox-cleanup` | 跑 | Outbox 保留清理（每 1 小时） | 表持续增长，最终由磁盘报警兜底 |
| `audit-retention` | 跑 | 审计日志保留（03:30） | 表持续增长，最终由磁盘报警兜底 |

三种「默认」的含义与开法：

- **跑**：无开关，每轮都执行；
- **不装配**：类上 `@ConditionalOnProperty(havingValue = "true")`，开关默认 false → **bean 不存在**，
  `yichen_scheduled_enabled` 里连这个 task 的序列都没有。开后指标才会出现；
- **早退**：bean 在，但方法体第一句 `if (!props.isEnabled()) return;` → `yichen_scheduled_enabled`
  有这条序列、值为 0，失败计数恒 0。开关键改成 true 后值变 1。

三个关键 ENV（默认 `false`，生产必须显式打开）：

```bash
YICHEN_LEDGER_INTEGRITY_ENABLED=true       # 账本一致性巡检
YICHEN_RECON_SCHEDULER_ENABLED=true        # 日终对账
YICHEN_BILLING_SCHEDULER_ENABLED=true      # 订阅账期推进 / 扣款 / 未知扣款收口 / 逾期宽限 / 试用到期
YICHEN_PAYMENT_RECOVER_ENABLED=true        # 悬置支付单回查
YICHEN_WEBHOOK_ENABLED=true                # Outbox 投递与死信重试
```

`scripts/check_scheduled_failures.py`（第 51 个脚本）五段：

1. **逐方法（R1）**：每个 `@Scheduled` 方法体里必须**恰好一次** `jobMetrics.failed("<任务名>")`。
   0 次＝新增任务忘了计数，2 次＝一次失败涨两份；
2. **名字唯一（R2）**：任务名两两不同，且总数等于方法数——两个任务共用一个名字，面板与告警上分不清是谁挂了；
3. **注册点（R3）**：`yichen.scheduled.failures` 必须以字面量出现在 `Counter.builder(…)` 里，写成常量名就溯源不到；
4. **告警接线（R4）**：`alerts.yml` 必须有一条 `expr` 引用 `yichen_scheduled_failures_total`，
   `alerts_test.yml` 必须有同名 `alertname` 断言——有指标没告警，面板看得到、但没人被叫醒；
5. **自证（R5）**：方法 ≥ 12、任务名 ≥ 12、文件 ≥ 6，解析器失灵时不许「0 个方法全部合规」。

排障：

- 面板「定时任务失败（1 小时增量）」上某条非零 → 按 `task` 名查上表，先判断它负责的钱/账是否需要立刻补跑；
- `YichenScheduledJobFailures` 响了 → 看应用日志里同名的 warn 与栈，修好后等下一轮，或用控制台的对应入口
  （对账重跑、扣款重扣、立即回查）补跑；
- 新增一个定时任务 → 方法体 catch 里必须加一行计数，否则 R1 直接红。

已知限制：只计方法体抛出的 `RuntimeException`；任务内部把失败转成返回值的部分（`Summary` 里的
`failures`）由各自 job 的既有指标覆盖；没有「上次成功时间」Gauge，任务卡住不返回（不抛异常）不在判据内；
脚本只核对「方法体里恰好一次」，不核对它在 `catch` 里还是 `try` 末尾。

## 拒绝响应的覆盖范围（ADR 0203）

契约里的 `401` / `413` / `429` 不是「文档装饰」，而是**代码里真实存在的出口**的镜像。三者的真实覆盖范围
与鉴权方式无关，因此不能按「声明了 `ApiKeyAuth` 的操作」来要求：

| 码 | 真实出口 | 覆盖范围 | 契约要求 |
|---|---|---|---|
| `413` | `RequestBodyLimitFilter` 直接拒；`ApiExceptionHandler` 在 chunked 请求被截断后按 `causedByPayloadTooLarge` 转 | **任何带请求体的请求**（`shouldNotFilter` 只判 `maxBytes <= 0`） | 每个带 `requestBody` 的操作必须声明 |
| `429` | `RateLimitFilter` / `MerchantRateLimitFilter`；`ApiExceptionHandler` 映射登录失败限流 | `ApiPaths.PROTECTED` 全前缀 + 登录端点 | 受保护前缀内必须声明、登录端点必须声明，且响应带 `Retry-After` |
| `401` | `ApiKeyFilter` / `ActuatorSecurityFilter` / `ConsoleSecurityConfig` / `ApiExceptionHandler` | 声明 `ApiKeyAuth` 的开放 API、控制台会话、Actuator 非健康端点 | 每个声明 `ApiKeyAuth` 的操作必须声明 |

`scripts/check_reject_coverage.py`（第 46 个脚本）守六段，改错一处就红：带请求体必须 `413`（反向：声明了
`413` 必须真带 body，否则是死声明）；受保护前缀与登录端点必须 `429`（反向：`429` 只能出现在这两类端点）；
声明 `ApiKeyAuth` 必须 `401`；`413` / `429` / `401` 的出口清单与真实文件**双向**比对（多一个文件说明绕开了
统一出口，少一个说明清单僵化）；三个共享响应必须 `$ref` 到 `ErrorResponse`；自证计数（带 body ≥ 35、
`ApiKeyAuth` ≥ 30、`413` ≥ 35、`429` ≥ 30、`401` ≥ 120、出口文件 ≥ 7）。

出口判定只认「真的写出状态」的四种形态：`setStatus(...)`、`status(HttpStatus.X)`、`SC_UNAUTHORIZED`
（过滤器的 401 走私有 helper，状态码是**实参**）、`sendError(...)`。`StatusMessages` 是「状态码 → 中文默认文案」
的集中兜底类（ADR 0191），它不产出响应；若按「出现码值或常量名」判定，整张文案表都会被扫成出口。

排障：调用方说「按契约不该有这个码」或「按契约看不出要带 Key」时，跑 `check_reject_coverage.py`；它绿而现象
还在，说明代码里存在一份**绕开统一出口**的写法（自己 `setStatus` / `ResponseEntity.status(413)` 这类数字
字面量），脚本的正则看不到，需要人工普查。

## 校验脚本自检（ADR 0165）

`scripts/check_*.py` 这 87 个脚本是「两处事实必须一致」的守卫。它们自己也会失效：每个脚本比的都是
两个集合，**集合为空时「A 的每个元素都在 B 里」永远成立**——解析器一旦退化，脚本不报错，而是报一个
漂亮的 OK。这叫空真（vacuous truth）。

判断「某个脚本在一条都扫不到时会不会红」的正确方法是**变异**，不是读代码：

```bash
# 1) 粗筛：把脚本里所有 re.compile 的 pattern 换成永不匹配的 (?!x)x，生成临时副本单独跑
#    同目录生成副本是为了让脚本里的 ROOT（按 __file__ 推导）仍指向仓库根
# 2) 精筛：粗筛若因语法错误没结论，就只替换那一个常量再跑一次
#    例：把 check_adr_index.py 的 ADR_REF_WORD 换成 (?!x)x
```

判据：**退出码 0 就是假守卫**（它认为「没东西要查」等于「查过了都没问题」）；退出码非 0 说明守卫生效
（报错文本是「解析没咬住」还是「真差异」都可以接受，前者更好排查）。

2026-12-26 的全仓体检结论（21 个脚本）：

| 结论 | 脚本 |
|---|---|
| 会红 | 其余 18 个（粗筛退出码非 0；粗筛因语法错误没结论的 7 个已逐常量精筛，或确认两侧都有显式下限） |
| **曾被确证是假守卫，已修** | `check_metric_names`（`alerts.yml` / 面板 `expr` 引用侧）、`check_adr_index`（`ADR NNNN` 与 `adr/NNNN` 两种写法）、`check_release_coordinates`（文档里指向本仓库的 github.com 链接） |

三处的下限与真实值：

| 脚本 | 常量 | 真实值 | 下限 |
|---|---|---|---|
| `check_metric_names` | `MIN_ALERT_REFS` / `MIN_DASHBOARD_REFS` | 17 / 9 | 12 / 5 |
| `check_adr_index` | `MIN_WORD_REFS` / `MIN_PATH_REFS` | 1328 / 110 | 1200 / 60 |
| `check_release_coordinates` | `MIN_REPO_LINKS` | 2 | 1 |

`check_adr_index` 的两侧是**分别计数、分别设限**的：合并成一个总数时，任一正则失配都会被另一侧掩盖
（1318 或 109 看着都像正常值），只有两个都失配才掉到 0——这种「少了一半」比「掉到 0」更难发现。

两条边界：下限是**量级守卫**，挡不住「解析到真实值的十分之一」（17 → 13 仍过 12），要挡得让下限跟随
真实值自动更新，那会把守卫变成「自己给自己发合格证」；变异只换 `re.compile` 的 pattern，对手写缩进栈
解析 yml 的脚本（如 `check_timing_config`）不适用，得逐常量人工补。

## 错误码契约（ADR 0166）

`docs/api.md` 的「错误码」表是客户端唯一的错误约定，它承诺两件事：**哪些码会出现**、
**响应体长什么样**。示例里的 message 不是装饰——客户端会拿它匹配和展示，写了代码里不存在的文案，
就是在教调用方等一个永远不会来的字符串。

```
python3 scripts/check_error_codes.py
```

| 检查 | 口径 |
|---|---|
| R1 文档 → 后端 | 表里每个码，必须在 `ApiExceptionHandler` 的 `HttpStatus.X` / `badRequest()`，或过滤器与 `ConsoleSecurityConfig` 的 `setStatus(SC_X)` / `writeJson` 里存在 |
| R2 后端 → 文档 | handler 与过滤器会返回的每个码，表里必须有行（403 就是这么发现的：商户停用 / Key 无权 / 控制台越权三个出口一直没有对应行） |
| R3 示例真实性 | 每个示例 message 按前缀命中「可回传 message 池」 |
| R4 下限 | 表≥7 行、示例≥8 个、后端码≥1 个、池≥8 条；解析侧扫空直接报缺口 |

「可回传 message 池」= handler 写死的 `Map.of("message", "…")` + 过滤器写出的 `{"message":"…"}`
（含 `_BODY` 常量）+ **handler 原样回传 `ex.getMessage()` 的异常**在代码里真实构造的字符串
（`new XxxException("…")` 与异常类自身的 `super("…")`，例：登录失败限流的文案只写在构造器里）。
示例里 `: PO-xxx` 这类变量与省略号只比前缀。

502 要特别注意：`ChannelException` 携带的「所有渠道下单失败: …」**不会**回给调用方，
`channelError` 刻意替换成固定的「支付渠道暂时不可用，请稍后重试」（`docs/security-audit.md`
的错误响应脱敏取舍）。文档写这条内部文案当示例，会误导客户端以为能拿到失败原因。

## 前端取值域与契约 enum（ADR 0167）

同一个取值域在仓里有四处声明：后端枚举、契约 `enum`、前端 `types.ts` 的字面量联合、前端标签表。
前三处各有人守，唯独**字面量联合的取值集合**没人比——ADR 0151 只比字段名，联合写成两个字面量
还是写成宽 `string`，在它眼里一样。

```
python3 scripts/check_ts_enum_contract.py
```

| 检查 | 口径 |
|---|---|
| R1 前端 → 契约 | `types.ts` 写成字面量联合的字段，契约同名字段必须有 `enum`，否则前端取值域是孤证 |
| R2 取值集合相等 | 差异按方向报后果：契约缺 = 后端真会返回、外部当未知；前端缺 = TS 收窄、`switch` 走不到 |
| R3 宽类型只计数 | 契约有 enum、前端写 `string` 不算错（更宽不丢信息），只统计数量盯趋势 |
| R4 下限 | schema ≥100、带 enum 的字段 ≥40、同名结构 ≥70、前端联合 ≥15，防解析器退化 |

契约的三种 enum 写法都认：字段内单行 `enum: [A, B]`、`properties` 里的 flow 写法
`{type: string, enum: [A, B]}`、块状数组（`enum:` 后跟 `- VALUE`，`AuditLogRow.action` 是这种）。
`null` 不参与比较——契约 `enum: [..., null]` 与前端 `| null` 是可空性，由 ADR 0157 守。

首跑抓到的缺口是 `LedgerIntegrityFinding.orderType`：契约只声明 `PAYMENT / REFUND / SETTLEMENT`，
而后端账本巡检 SQL 里还有 `MANUAL`（人工补账凭证）与 `REVERSAL`（无源红冲），两者都是 ADR 0129
之后真会进响应的类别。按契约写校验的外部调用方会把这类单据当未知值——而这恰恰是「账对不上要人
介入」的时候，最不该被静默丢弃。

## 契约枚举溯源（ADR 0168）

ADR 0167 守住了「前端联合 ↔ 契约 `enum`」，ADR 0156 守住了状态域，但契约 61 个带 `enum` 的字段里
有 38 个是非状态字段——ADR 0156 明确把它们「交给别的检查」，而那个检查此前并不存在。后果是后端的
取值域与契约的 `enum` 之间没有任何机器可读的绑定：**后端加一个值，契约静默落后**。

```
python3 scripts/check_enum_sources.py
```

| 检查 | 口径 |
|---|---|
| R1 必须声明来源 | 每个非状态 `enum` 字段（数组标在 `items` 上）都要有 `x-enum-source`，缺了就是「取值域没有溯源」 |
| R2 `enum:类型` | 后端该枚举（含嵌套、包私有）的常量集合必须与契约值集合相等，差异按方向说后果 |
| R3 `sql:列名` | 后端 SQL 该别名下的字符串字面量集合必须与契约值集合相等（`'X' AS col` 与 `CASE … END AS col` 都算） |
| R4 `contract` | 必须进脚本的 `REASONS` 白名单逐条写明「为什么没有 Java 类型承载」与「谁在守」，命不中报豁免失效 |
| R5 下限 | 字段 ≥30、真溯源 ≥15、`contract` ≥12、后端枚举 ≥15，防解析器退化（ADR 0165）；M121 后 `contract` 由 21 降到 15，下限随之从 15 调到 12，不卡在真实值上 |

状态字段（`status` / `batchStatus` / …）归 ADR 0156，本脚本跳过，不设双头。三种来源写法：

```yaml
        issue:
          type: string
          x-enum-source: enum:LedgerIntegrityIssue
          enum: [MISSING_ENTRY, UNBALANCED_ENTRY, ...]
```

首跑抓到的缺口是 `LedgerIntegrityFinding.issue` / `LedgerIntegrityBucket.issue`：后端
`LedgerIntegrityIssue` 有七个常量，`DUPLICATE_ENTRY`（同一笔钱被独立记了两次，ADR 0130 决策 5）
会经账本巡检返回到响应里，前端 `types.ts` 的联合、`LedgerIntegrityView` 的标签与一键红冲按钮
都包含它——**只有对外契约停在六个值**。第三方按契约写 `switch`，这个「最该被人看见」的类型会落到
`default`。同批修掉的还有 `ChargeRecoverResult.outcome` 与 `RefundReplayResult.outcome`
（描述点名了 `SettlementOutcome` / `RefundReplayOutcome` 却只有一个 `example`），以及
`ReconTicketTimelineEntry.action`（与 `AuditLogRow.action` 同源，此前没有任何约束）。

`contract` 里最值得盯的是差异类型（`ReconItem.diffType` 等）：它的取值散在对账 SQL 的过滤条件与
`ReconciliationServiceImpl` 的字符串里，没有 Java 类型承载。收敛成枚举后可以改标 `enum:`，
届时这条白名单会自己失效并提醒删掉条目——M121（ADR 0169）已经这样做了。

## 差异类型枚举与契约子集（ADR 0169）

ADR 0168 的 21 处 `contract` 里差异类型占 6 处，且后端只有一个 `private static final String MATCHED`，
其余四值散在字面量与 `i.diff_type = '…'` 过滤条件里。这个口径同时被对账页、差异工单、结算出账闸门
使用，改错一个字符串构建全绿。M121 把它收敛成 `core.reconciliation.ReconciliationDiffType`，
六处改标 `enum:ReconciliationDiffType`，`REASONS` 里六条随之失效并删除。

「只开放一部分」是合法的业务事实，但必须写在字段旁：

```yaml
        diffType:
          type: string
          x-enum-source: enum:ReconciliationDiffType
          x-enum-subset: 工单只记真实差异，MATCHED 不生成工单，四类之外的值不会出现
          enum: [LOCAL_ONLY, CHANNEL_ONLY, AMOUNT_MISMATCH, STATUS_MISMATCH]
```

| 检查 | 口径 |
|---|---|
| R2 子集 | `enum:X` 的值集合小于 X 的常量集合时，必须写 `x-enum-subset` 说明为什么某些值不会出现 |
| R6 子集下限 | 真子集命中 ≥3，防「把子集豁免写宽了悄悄放行」 |
| 豁免失效 | 写了 `x-enum-subset` 却不是真子集（或字段已不存在），报失效——豁免不是终身制 |

本期四处真子集：`ReconTicket.diffType`、`ReconTicketRow.diffType`、`SettlementBlockerView.diffTypes`
（工单只记真实差异）与 `RerunDiffChange.fromDiffType`（重跑只列变化的组，前后都 `MATCHED` 的组不进来）。

SQL 里的 `'MATCHED'` 字面量仍是字符串——数据库值无法引用 Java 枚举，这一段一致性由对账集成测试兜：
枚举改名而 SQL 没跟，计数断言会直接红。

## 差异工单状态机（ADR 0170）

差异工单是「对账出问题后唯一的人工出口」。`OPEN → RESOLVED` 是单向的：`RESOLVED` 不回 `OPEN`，
要重开只能新建工单（否则处理说明被覆盖，事后追责看不到原始判断）。

```
python3 scripts/check_state_machine_doc.py
```

`ReconTicketStatus` 带 `Map<…> ALLOWED` 白名单，因此自动进状态机文档的校验：`docs/state-machine.md`
必须有「差异工单」一节、迁移表与 `ALLOWED` 双向相等、终态集合逐个相符。脚本侧 `SECTION_ENUM` 加
`"差异工单": "ReconTicketStatus"`，`MIN_ENUMS` 6 → 7、`MIN_DOC_ROWS` 28 → 29。

两处口径同步：

- `BacklogMetrics.TICKET_STATUSES` 改为 `Arrays.stream(ReconTicketStatus.values()).map(Enum::name)` 派生——
  以前是手抄 `List.of("OPEN", "RESOLVED")`，新增状态时指标会静默少一类；
- `check_status_labels.py` 的 `TicketStatus` 域从 `BacklogMetrics` 的字面量改到枚举（字面量已不存在，
  不改来源这条守卫会直接报「解析不到任何取值」）。

批次状态（`BatchSummary.status` 恒为 `COMPLETED`）本期不建模：只有一个取值，建枚举只是常量加空迁移表，
守不住任何东西；真值出现第二个（`RUNNING` / `FAILED`）再建。

## 审计动作枚举（ADR 0171）

控制台 46 个审计动作名，唯一来源是 `app/src/main/java/io/github/rock/yichen/pay/app/console/AuditAction.java`。
控制器调用 `auditRecorder.record(authentication, AuditAction.PAYMENT_CLOSE, "PAYMENT_ORDER", …)`，
写库取 `action.name()`；旧的字符串重载保留，但新代码一律传枚举（拼错编译期就红）。

```
python3 scripts/check_audit_actions.py
```

六段守卫：R1 后端动作都有前端中文标签、R2 前端无死选项、R3 契约 enum 与后端相等、R4 形状、
**R5 枚举常量与调用点引用双向相等**（死动作与未声明引用都报）、**R6 一个动作不跨 `targetType`**。

R6 的两条白名单写在脚本 `RESOURCE_EXEMPTIONS` 里，命不中同样报错：

| 动作 | 为什么豁免 |
|---|---|
| `MANUAL_REVIEW_MARK` | 同一动作按单据类型分叉资源（`PAYMENT_ORDER` / `REFUND_ORDER`） |
| `MANUAL_REVIEW_REVOKE` | 资源运行期取自被撤销的记录，静态不可知 |

**R6 的边界**：它只守「同一动作在不同调用点写了不同 `targetType`」。单调用点动作把资源写成另一个
**合法**类型，静态看不出来——没有「动作 → 应然资源」的映射，也刻意不建（两者不是一对一）。这类错由
「写入后按资源过滤查得到」的集成测试守。

## 写入口必须留痕（ADR 0195）

上面那组守卫只问「已登记的动作用得对不对」，**不问「这个写入口登记了没有」**。M147 之前 47 个控制台
写映射里有 4 个一条审计都不写：`POST /api/console/merchants`（建商户）、`POST /api/console/users`
（建用户）、`POST /api/console/auth/login`、`POST /api/console/auth/logout`。后果是审计页筛
「新建商户」「登录」只有空结果，看的人会得出「这段时间没人做过」。

```
python3 scripts/check_console_write_audit.py
```

六段守卫：R1 每个写映射（`@Post/Put/Patch/DeleteMapping`）的方法体里必须有 `auditRecorder.record(`、
R2 第 2 个实参必须 `AuditAction.<CONST>`（裸串报红）、R3 一个方法只记一条、R4 豁免表默认空（写了理由
且必须命中）、R5 自证计数（写映射 ≥ 40 且覆盖数 = 写入口数 − 豁免数）、R6 引用的动作必须在
`AuditAction` 里声明。

登录/登出两条的细节：登录成功后 targetId 是用户 id、detail 记 `ip=`；登出必须在 `clearContext()`
之前取 `Authentication`，未登录的登出是幂等 no-op、不写一条没有 actor 的审计。建用户的 detail 只写
用户名与角色，**明文密码不进审计**。

`targetType` 本身不建枚举：审计表的 `target_type` 列里还有 `MONTH_STATEMENT` 这种为了长度的短写法，
硬建会把注释里的取舍变成编译约束。

## 读接口必须切片（ADR 0196）

控制台的租户隔离由两条防线合起来完成，缺一条就漏：

| 防线 | 在哪 | 管什么 |
|---|---|---|
| 角色门禁 | `ConsoleSecurityConfig` 的 `requestMatchers(...)` 链 | 这个角色能不能进这个路径 |
| 租户切片 | 控制器方法体里的 `ConsoleSupport.tenantScope(user)` | 进来的人看到哪些商户的数据 |

正确组合：路径落在 `authenticated()` 就必须切片，落在 `hasRole("PLATFORM_ADMIN")` 就不该把
`tenantScope` 当切片值用。`tenantScope(user)` 存在第二种合法用法——反向门禁
`if (tenantScope(user) != null) throw new AccessDeniedException(...)`，它要求「必须不是商户」，
出现在管理员端点里是纵深防御，脚本不会按切片误判。

```
python3 scripts/check_console_tenant_scope.py
```

六段守卫：R1 每个 GET 的方法体必须有 `tenantScope(` 或 `requireMerchant(`，两者都没有就必须在管理员
门禁下或进白名单（public 读入口不在白名单即红）；R2 把 `tenantScope` 当切片值用的 GET 不得被管理员
门禁覆盖；R3 安全配置里每条 `/api/console/` 开头的 matcher 必须命中一个「方法 + 路径」（`*` / `**`
通配），命不中就是拼错、端点静默落 catch-all；R4 白名单（`/auth/me`、`/auth/csrf`）写理由且必须命中；
R5 `String scope = ConsoleSupport.tenantScope(user);` 的局部变量必须在同一方法体里再被引用一次；
R6 自证计数 GET ≥ 50、`authenticated()` ≥ 40、管理员 ≥ 8、matcher 命中 ≥ 20。

运行时这一层由 `ConsoleTenantScopeIntegrationTest` 兜：商户用户只看到本商户的行、传别家
`?merchantId=` 不能放宽（切片优先于参数）、跨商户运营视图对商户 403 对管理员 200。静态守卫证明
「代码里有 `tenantScope`」，运行时用例证明「切片真的生效」——两者不重叠，缺一个都会留缝。

## 开放 API 的商户范围口径（ADR 0197）

开放 API 的租户防线只有一个入口 `ApiMerchantScope.of(merchantKey, merchantId)`：

| 调用方 | `MERCHANT_KEY_ATTRIBUTE` | `MERCHANT_ATTRIBUTE` | `of(...)` 返回 |
|---|---|---|---|
| 平台全局密钥 | 不设 | 默认商户 | `null`（不限） |
| 商户密钥 | `true` | 本商户 | 本商户 |
| 开放模式（未配密钥） | 不设 | 不设 | `null`（不限） |

控制器里若直接把 `MERCHANT_ATTRIBUTE` 当范围传下去，平台密钥会被误限成默认商户：查别家商户的支付单
返回 404，退款与关单同样 404——超级密钥做不到的事商户密钥反而做得到，而且 404 看着就是「不存在」，
没有任何异常与日志。写入口（建单、建订阅、建套餐）虽然 `null` 与默认商户最终落点相同，也必须走同一条
口径，否则复制粘贴一处读接口就会继承这个坑。

```
python3 scripts/check_api_merchant_scope.py
```

六段守卫：R1 `MERCHANT_ALLOWED_PREFIXES` 非空且每个前缀至少命中一个真实端点（拼错/死前缀报红）；
R2 这些前缀下的每个端点方法体必须至少一次 `ApiMerchantScope.of(`；R3 剔掉 `of(...)` 实参后方法体不得
再出现 `merchantId`（白名单须写理由）；R4 `of(` 的两个实参必须依次是 `merchantKey`、`merchantId`
（传反了编译照样通过）；R5 白名单条目必须命中真实端点、理由不短于 8 字；R6 自证计数——端点数 ≥ 16、
前缀 ≥ 4、`of` 调用 ≥ 16，且 `ApiMerchantScope` 里的 static String 方法只有 `of` 一个。

运行时由 `ApiMerchantScopeIntegrationTest` 兜：平台密钥能查/退/关任意商户的支付单、商户密钥跨商户
一律 404、平台密钥建单落默认商户而商户密钥建单落本商户；`ApiMerchantScopeTest` 另钉住「商户密钥却
没有商户标识时抛异常，不静默放开」。

## 开放 API 的路径清单只有一份（ADR 0198）

一条开放 API 路径要在四个地方同时生效，此前四处各列一遍字面量：

| 消费者 | 决定 | 改动前条数 |
|---|---|---|
| `ApiKeyFilter` | 要不要验 API Key | 7 |
| `RateLimitFilter` | 要不要按来源 IP 限流 | 7 |
| `MerchantRateLimitFilter` | 要不要计入商户配额 | **6** |
| `ConsoleSecurityConfig` | 要不要放行 CSRF | 8 |

`/api/plans` 抄全了三处、**商户配额那处漏了**：商户密钥打 `/api/plans**`（列表、建套餐、建价目、
归档）完全不受配额约束，同一请求打到 `/api/subscriptions` 立刻 429。默认
`yichen.rate-limit.merchant-requests-per-minute=0`（关闭）所以线上无感，配置一开就是单个商户可打穿的
缺口。

现在唯一来源是 `ApiPaths`：

| 常量 | 条数 | 语义 |
|---|---|---|
| `PROTECTED` | 7 | 受 API Key 保护的开放 API 前缀 |
| `MERCHANT_ALLOWED` | 5 | 商户密钥可访问的前缀，必须是 `PROTECTED` 子集（对账与调试只给平台密钥） |
| `PUBLIC` | 1 | 刻意匿名，`/api/notifications` 由渠道适配器自己验签 |

`matches` 按路径段匹配：`/api/plans` 命中 `/api/plans/PLAN-1`，但不命中 `/api/plans-archive`。
`/actuator` 不进 `ApiPaths`——它由 `ActuatorSecurityFilter` 用运维密钥单独保护，只出现在
`ConsoleSecurityConfig` 的 CSRF 放行里，属该文件独有的例外。

```
python3 scripts/check_api_prefix_lists.py
```

六段守卫：R1 四个消费者里不得再出现受管前缀的字面量且必须引用 `ApiPaths`；R2 `MERCHANT_ALLOWED ⊆
PROTECTED`、`PUBLIC` 与 `PROTECTED` 不相交、每条至少两段；R3 `app/api` 的每个端点必须落在
`PROTECTED` 或 `PUBLIC`（否则这个端点对匿名开放）；R4 三条清单每条都必须命中真实端点（死前缀报红）；
R5 `PUBLIC` 下端点委派的方法体必须含 `verify`（公开端点不验签等于裸奔）；R6 自证计数——端点 ≥ 24、
`PROTECTED` ≥ 7、`MERCHANT_ALLOWED` ≥ 5、`PUBLIC` ≥ 1。

新增 `/api/*` 前缀时仍需人工往 `ApiPaths` 里加一条：脚本只保证「加了之后四处一致」，判断不了
「这个前缀该不该受鉴权保护」。


## Actuator 的对外路径只有一份来源（ADR 0199）

`/actuator` 这个前缀此前硬编码在九处：安全三处（`ActuatorSecurityFilter` 的前缀判定与 health 豁免、
`ConsoleSecurityConfig` 的 CSRF 放行与 `permitAll`、`SpaFallbackResourceResolver` 的「不进 SPA 回退」），
部署四处（compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、`e2e.sh`），文档两处。而
`application.yml` 里从来没写过 `management.endpoints.web.base-path`，一直靠 Spring 的默认值活着。

运维要「别把 Actuator 暴露在 `/actuator`」（反代白名单、扫描器噪声）很常见，一旦加上
`base-path: /manage`，四处同时静默失效，且失败方向最糟：

| 后果 | 机制 |
|---|---|
| 运维密钥保护失效、指标对外裸奔 | 过滤器判 `startsWith("/actuator/")` 不命中 `/manage/prometheus`，直接放行 |
| `/manage/prometheus` 变成一张网页 | 不在后端前缀里 → 被 SPA 回退成 `index.html`（**200 + HTML**） |
| 部署卡住 | compose healthcheck 与 `smoke.sh` 打 404，重试耗尽后 unhealthy |
| `ServiceDown` 误报 | Prometheus 抓 404，`up == 0` |

现在唯一来源是配置本身：

```yaml
management:
  endpoints:
    web:
      base-path: ${YICHEN_ACTUATOR_BASE_PATH:/actuator}
```

代码侧 `ActuatorPaths` 用 `@Value` 读同一个键、同一默认值，提供 `base()` / `health()` /
`isHealth(path)` / `matches(path)` / `spaPrefix()`，按路径段匹配（`/manage/healthcheck`、
`/manage-archive` 都不算）。三个 Java 消费者全部改派生，不再出现 `/actuator` 字面量。

**改 base-path 时，部署四处必须人工同步**（它们是部署工件，运行时读不到应用的 yml）。所以守卫脚本
负责在「不同步」时当场报红：

```
python3 scripts/check_actuator_path.py
```

六段：R1 除 `ActuatorPaths` 外不得出现 `/actuator` 字面量；R2 yml 必须显式声明且默认值与代码里的
`@Value` 默认值一致；R3 四个部署工件的路径必须等于 `base + /health` 或 `base + /prometheus`；
R4 `metrics_path` 的末段必须在 `exposure.include` 里；R5 三个 Java 消费者都必须引用 `ActuatorPaths`；
R6 自证计数——部署点 ≥ 4、消费者 ≥ 3。

**旧地址保持 404，不会变成首页**：`SpaFallbackResourceResolver` 的后端前缀集合里永远包含历史的
`actuator/`。base-path 改成 `/manage` 后 `/actuator/prometheus` 在 Spring 里已不存在，但它必须是 404——
若被 SPA 回退成 200 的 `index.html`，人和探针都会以为端点还在。

## 定时任务的触发时区只有一份来源（ADR 0200）

`cron` 的语义是**本地时间**，Spring 取 JVM 默认时区。基础镜像 `eclipse-temurin:21-jre`（Ubuntu）
默认 `TZ=UTC`，而 `Dockerfile` 里从来没有 `ENV TZ`——所以容器里的 cron 实际按 UTC 触发。

14 个 `@Scheduled` 里 10 个是 cron，其中 **3 个完全没写 `zone`**，正好是最重的三个：

| 任务 | cron | 不写 zone 时容器里的实际触发时刻（北京时间） | 为什么这个时刻有害 |
|---|---|---|---|
| `ReconciliationScheduler` | `0 30 1 * * ?` | 09:30 | 对账撞营业高峰，与回调、退款重放争同一批行锁 |
| `LedgerIntegrityMonitor` | `0 40 4 * * ?` | 12:40 | 全账试算平衡要扫 `journal_line` 全表，白天借走 IO 与连接池 |
| `AuditLogRetentionJob` | `0 30 3 * * ?` | 11:30 | 批量 `DELETE` 超期审计，持锁与审计写入互斥 |

`ReconciliationScheduler` 尤其刺眼：它已经在构造器里注入 `yichen.reconciliation.zone` 用来**算业务日**
（算得对），`@Scheduled` 却没有 zone——**同一个类里两套时区**，一个决定「算哪一天的钱」，
一个决定「什么时候跑」，后者随镜像漂走。

这件事在 `./mvnw verify` 里完全隐形：测试直接调 `runOnce()`，`@Scheduled` 不真触发；本机是
`Asia/Shanghai`，本地 compose 看到的也是「凌晨跑」；ADR 0163 的守卫只看「键有没有定义、默认值是否一致、
文档覆盖」，从不看 `zone` 属性；ADR 0143 只要求 yml 键有读者，不要求注解有时区。

现在唯一来源是配置本身：

```yaml
yichen:
  schedule:
    zone: ${YICHEN_SCHEDULE_ZONE:Asia/Shanghai}
```

10 个 cron 型注解的 `zone` **逐字**写着 `${yichen.schedule.zone:Asia/Shanghai}`；4 个
`fixedDelayString` 任务（Webhook 投递轮询、积压检查、退款补偿、Outbox 清理）**不带** zone，因为相对间隔
与时区无关。容器侧由 `Dockerfile` 的 `ENV TZ=Asia/Shanghai` 兜底，与上面的默认值同值。

**触发时区与业务时区是两件事**：`yichen.billing.zone` / `yichen.reconciliation.zone` 决定
「一笔钱算哪一天、账期从哪一刻切」，`yichen.schedule.zone` 决定「这批后台任务在本地时间什么时候跑」。
今天同值是巧合，将来业务按 UTC 结算但仍希望凌晨本地跑时，混用一个键就只能二选一。

**不给 compose 的 app 服务加 `TZ`**：`check_compose_env.py`（ADR 0145）要求 compose 设的每个变量都能在
`application*.yml` 里找到 `${NAME}` 占位符，而 `TZ` 是 JVM 级变量、不该出现在 Spring 配置里。
`Dockerfile` 的 `ENV` 会进入容器环境，`docker compose up` 一样拿得到。

守卫脚本：

```
python3 scripts/check_schedule_zone.py
```

六段：R1 每个 cron 型 `@Scheduled` 的 `zone` 必须**逐字**等于单一来源字面量（非空只挡住「忘了写」，
挡不住「写了另一个键」）；R2 yml 必须声明 `yichen.schedule.zone` 且默认值与注解一致；R3 `Dockerfile`
必须有 `ENV TZ=` 且与 R2 同值；R4 固定间隔任务不得带 zone；R5 `yichen-pay-app/src/main` 不得出现
**空参**的 `ZoneId.systemDefault()` / `TimeZone.getDefault()` / `LocalDate.now()` / `LocalTime.now()` /
`LocalDateTime.now()` / `new Date()`；R6 自证计数（cron ≥ 9、固定间隔 ≥ 3、涉及文件 ≥ 5）。

R5 只认空参：`LocalDate.now(reconciliationZone)` 这种**带参**形式显式传了配置的时区，是正确写法
（控制台有两处就是这么写的）。

**要确认时区在容器里真的生效，只能实跑**（脚本只静态核对）：

```bash
docker run --rm --entrypoint date <镜像>            # 应输出 CST
docker run --rm -e YICHEN_SCHEDULE_ZONE=UTC <镜像>  # 只改 Spring 配置，date 仍是 CST
```

第二条是刻意的：`ENV TZ` 决定 JVM 默认时区（进程级），`YICHEN_SCHEDULE_ZONE` 只改注解上的触发时区。
两者分开意味着「日志时间戳」和「任务触发时刻」可以分别调，但也意味着**只改一个不会同时变**。

## 定时任务清单（ADR 0163）

20 个定时配置键全部列在这里：`application.yml` 里有定义、`@Scheduled` 占位符里的默认值与之一致、
本节也给了记录。三处任何一处漏写或写岔都由脚本挡住：

```
python3 scripts/check_timing_config.py
```

为什么需要这道门禁：ADR 0143 只守「yml → 代码」，ADR 0144 只守**没写默认值**的占位符，
`${yichen.billing.charge-cron:0 5 * * * *}` 两边都放过——首跑就抓到 7 个键在 yml 里完全没定义，
运维想改扣款频率得去读 Java 源码猜环境变量名；11 个键在本节没有任何记录。

| 任务 | 配置键 | 默认值 | 说明 |
|---|---|---|---|
| 定时任务触发时区 | `yichen.schedule.zone` | `Asia/Shanghai` | 所有 cron 任务共用的触发时区（ADR 0200），与 Dockerfile 的 `ENV TZ` 同值 |
| 悬置支付单回查 | `yichen.payment.recover.cron` | `0 20 */2 * * ?` | 每两小时第 20 分，结果未知的支付单重放或只读回查（ADR 0036 / 0115） |
| 账本一致性巡检 | `yichen.ledger.integrity.cron` | `0 40 4 * * ?` | 每天 04:40，受 `yichen.ledger.integrity.enabled` 控制（默认关） |
| 审计日志保留 | `yichen.audit.retention.cron` | `0 30 3 * * ?` | 每天 03:30 分批删除超期审计日志（ADR 0026） |
| 订阅计费推进 | `yichen.billing.cron` | `0 30 2 * * ?` | 每天 02:30 推进到期账期并出账（ADR 0031），受 `scheduler-enabled` 控制 |
| 账单逾期检查 | `yichen.billing.overdue-cron` | `0 0 3 * * ?` | 每天 03:00 把到期未付账单的订阅置 `PAST_DUE`（ADR 0032） |
| 自动扣款 | `yichen.billing.charge-cron` | `0 5 * * * *` | 每小时第 5 分扣到期账单（ADR 0033），失败按阶梯重试 |
| 未知扣款收口 | `yichen.billing.charge-resolve-cron` | `0 */10 * * * *` | 每 10 分钟处理「结果未知」的扣款（ADR 0035） |
| 逾期宽限收口 | `yichen.billing.past-due.cron` | `0 30 4 * * ?` | 每天 04:30 取消逾宽限期仍未付的订阅（ADR 0039） |
| 试用到期收口 | `yichen.billing.trial-expiry-cron` | `0 15 * * * *` | 每小时第 15 分处理试用到期（ADR 0050） |
| 计费任务时区 | `yichen.billing.zone` | `Asia/Shanghai` | 上面五个 billing cron 共用的时区 |
| 日终对账 | `yichen.reconciliation.cron` | `0 30 1 * * ?` | 每天 01:30 对前一业务日对账（ADR 0002），受 `scheduler-enabled` 控制 |
| 退款卡单重放 | `yichen.refund.recovery-interval-ms` | `60000` | 每 60 秒重放 `PROCESSING` 超时的退款单（ADR 0003） |
| 退款重放首次延迟 | `yichen.refund.recovery-initial-delay-ms` | `60000` | 启动后 60 秒才开始第一轮 |
| Outbox 投递 | `yichen.webhook.poll-interval-ms` | `2000` | 每 2 秒投递一批待发事件（ADR 0002），受 `yichen.webhook.enabled` 控制 |
| 投递首次延迟 | `yichen.webhook.initial-delay-ms` | `2000` | 启动后 2 秒开始第一轮 |
| Outbox 清理 | `yichen.webhook.cleanup-interval-ms` | `3600000` | 每 1 小时清理超保留期的已发/死信/PENDING 事件 |
| 清理首次延迟 | `yichen.webhook.cleanup-initial-delay-ms` | `600000` | 启动后 10 分钟开始第一轮 |
| 积压告警检查 | `yichen.webhook.alert-interval-ms` | `60000` | 每 60 秒检查最老 PENDING 与 DEAD 数量（ADR 0022） |
| 告警检查首次延迟 | `yichen.webhook.alert-initial-delay-ms` | `30000` | 启动后 30 秒开始第一轮 |

读法：

- **cron 是 6 段**（秒 分 时 日 月 周），不是 Linux crontab 的 5 段。`0 30 2 * * ?` 是凌晨 2:30，
  `0 5 * * * *` 是每小时第 5 分钟。
- **`*-interval-ms` / `*-initial-delay-ms` 是毫秒**，`fixedDelay` 语义（上一轮结束到下一轮开始），
  不是固定频率。
- 每个任务另有自己的开关（`yichen.billing.scheduler-enabled`、`yichen.webhook.enabled`、
  `yichen.ledger.integrity.enabled` 等），cron 只决定「开着的时候多久跑一次」。
- 脚本只比对**本节写出来的表达式与毫秒值**，中文说明写错不影响判定——不猜「每小时第 5 分钟」对应
  哪个 cron，那类解析只会自己造假差异。R2 顺带守住「注解默认值 == yml 默认值」：同一个默认值写两处，
  只改一边时行为取决于键最终有没有被定义，是最难排查的差异。

## 校验脚本的登记簿（ADR 0209）

到 M160 共 51 个校验脚本，它们是这个仓库唯一的质量基础设施。但「有哪些守卫、谁设计的、在哪跑、
序号是几、一共几个」此前没有单一登记簿，每一格都能静默漂移：

- `check_page_items_contract.py` 的 docstring 写着「（ADR 0188）」，而 0188 正文一次都没写它的名字；
- ADR 0198 / 0199 写「进 CI 的 test job」，实际两个都在 `console` job——去 `test` 的日志里找，
  永远找不到，最自然的结论是「它没跑」；
- 「校验脚本自检」一节的总数曾停在 50，真实 51；M162 又加了一个，现在是 53。

`scripts/check_script_registry.py`（第 52 个脚本）七段：

1. **引入 ADR 点名**：每个脚本 docstring 里**首个** `ADR NNNN` 指向的 ADR，正文必须出现这个脚本名；
2. **CI 恰好一次**：每个脚本在 `ci.yml` 里被调用且只被调用一次，顺带解析出它落在哪个 job；
3. **ADR 编号存在**：docstring 的 `ADR NNNN` 必须指向 `docs/adr/NNNN-*.md`；
4. **job 声明一致**：文档里**同行**声明「脚本 + X job」的，必须等于实测所在 job（跨行与句中不出现
   脚本名的写法不查——猜不了，ADR 0165 同族）；
5. **现在时总数**：`scripts/check_*.py` 之后紧跟的「这 N 个脚本」，N 必须等于真实总数。只认这一种
   句式，泛化会把「全仓体检 21 个脚本」这类历史叙述一起判红；
6. **序号**：现役脚本的「第 N 个脚本」两两不同，且 max(N) 等于脚本总数（加脚本不写序号、删脚本
   不改序号都会红）；退役脚本走 `RETIRED` 显式登记，键必须是真实历史名、值必须是现役接管者；
7. **自证计数**：脚本 ≥ 45、CI 引用数等于脚本数、ADR 点名 ≥ 45、序号声明 ≥ 20、job 声明 ≥ 10。

当前实测：87 个脚本，`docs` job 39 个 + `console` job 48 个；引入 ADR 点名 87/87；序号 26–87 连续、
最大 87 = 总数；1 条退役登记（`check_status_literals` → `check_column_domains`，ADR 0175）。

| 现象 | 结论 |
|---|---|
| 某个脚本「不知道是干嘛的」 | R1 报它没有 ADR 点名 |
| 文档说在 `test` job 跑，但那里找不到 | R4 报实际所在 job |
| 文档里的脚本总数与实际不符 | R5 直接列出两边的数 |
| 新增脚本忘了写「第 N 个」 | R6 锚点断裂（max ≠ 总数） |

排障：新增一个脚本要四件事一起做——docstring 首句写「（ADR NNNN）」、让那篇 ADR 正文点名它、
在对应 job 加一行调用、在文档里写「第 N 个脚本」且 N 等于新总数。

## 排障捷径

- **指标返回 401**：`YICHEN_ACTUATOR_API_KEY` 与 Prometheus `basic_auth.password` 不一致
- **Prometheus 目标 `DOWN`**：确认应用与 Prometheus 在同一 compose 网络、端口为容器内 8080，
  不要填 `127.0.0.1:8080`
- **Grafana 面板无数据**：先看 Prometheus `/targets`，再看数据源 URL 是否为 `http://prometheus:9090`
- **Gauge 恒为 0 但确实有积压**：数据库查询异常时 Gauge 返回 0，查应用日志里的
  `查询 Outbox 状态指标失败` 一类 debug 日志；同时以 `/actuator/health` 判断数据库是否可用
- **告警不触发**：规则文件改动后需要 `POST /-/reload` 或重启 Prometheus；确认 `rule_files` 路径已挂载
