# ADR 0174：状态列的值域以建表 CHECK 为单一来源

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M126
- 相关：ADR 0164（状态机文档与白名单双向一致）、ADR 0167（前端标签可溯源）、ADR 0169（差异类型收敛成枚举）、ADR 0173（引用侧纳入守卫）

## 背景

状态取值在这个仓库里同时存在三份口径：

1. 建表的 `CHECK (status IN (...))` —— 11 张表有；
2. 后端状态枚举 —— `PaymentStatus`、`RefundStatus`、`SubscriptionStatus`、`InvoiceStatus`、
   `SettlementStatus`、`PlanStatus`、`PlanPriceStatus`、`PaymentMethodStatus`、`ReconTicketStatus` 共 9 个；
3. 查询与统计 SQL 里的字面量 —— 主代码 100 处，涉及 22 个取值、9 个别名。其中带别名的
   （`r.status = 'SUCCEEDED'`）40 处，不带别名的（`SET status = 'PENDING'`、
   `COUNT(*) FILTER (WHERE status = 'OPEN')`）60 处。

其中只有第 2 份被守：`check_state_machine_doc` 守「枚举白名单 ↔ 状态机文档」，
`check_status_labels` 守「枚举 ↔ 前端标签」，`check_contract_enums` / `check_enum_sources` 守
「枚举 ↔ 契约」。第 1 份与第 3 份**没有任何自动核对**。

### 缺口一：最核心的两张表没有 CHECK

`payment_order` / `refund_order` 是 V1 的元老表，状态列是裸的
`status VARCHAR(32) NOT NULL`，**一条 CHECK 都没有**；而后来建的 11 张表全都带 `ck_*_status`。
也就是说：订阅、账单、结算批次、商户、Outbox 的状态写不进非法值，最贵的支付单和退款单反而可以。

后果不是报错而是两种静默：写进 `'SUCCESS'`（少一个 D）会成功；之后
`PaymentStatus.valueOf("SUCCESS")` 抛 `IllegalArgumentException` 变成 500，或者更隐蔽——按
`status = 'SUCCEEDED'` 过滤的运营面板查不到它，单据从视图里「消失」，但钱和凭证都在。

### 缺口二：SQL 字面量没人比对

`JdbcRefundOrderRepository` 写 `r.status = 'SUCCEEDED'`，`JdbcOutboxRepository` 写
`o.status = 'PENDING'`，`ConsoleQueryRepository` 里 34 处按状态过滤与统计。枚举常量一旦改名
（M116 时就动过 `ReconTicketStatus` 的口径），SQL 里没跟着改：编译期不报、CI 不报、脚本不报，
运行时恒 0 或恒空。

更要紧的是：100 处里 **60 处没有别名**。`UPDATE outbox_event SET status = 'PENDING'`、
`COUNT(*) FILTER (WHERE status = 'OPEN') FROM invoice` —— 这类写法连"别名指向哪张表"都没有，
只按 `alias.status` 去找会直接漏掉六成，而且漏掉的恰好是仓储层所有状态写入语句。

### 缺口三：CHECK 与枚举可能分叉，且无人保证

实测「有枚举的 7 张表」当前 CHECK 集合与枚举常量集合**完全相等**，包括 V26 把 subscription 从
4 值扩到 5 值、V30 / V31 两次 `DROP` + `ADD` 重建 settlement 约束。但这是纪律还是巧合无从判断——
没有任何守卫。ADR 0109 / 0111 之后的重建式演进（`DROP CONSTRAINT` 后同名 `ADD`）让「最后一次
ADD 才是有效域」成为一个隐式约定，脚本必须按版本顺序累积才能读对。

## 决策

### 1. V38 给两张元老表补 CHECK，取值写死后端枚举

```sql
ALTER TABLE payment_order
    ADD CONSTRAINT ck_payment_status
        CHECK (status IN ('CREATED', 'PAYING', 'SUCCEEDED', 'FAILED',
                          'REFUNDING', 'PARTIALLY_REFUNDED', 'REFUNDED', 'CLOSED'));

ALTER TABLE refund_order
    ADD CONSTRAINT ck_refund_status
        CHECK (status IN ('CREATED', 'PROCESSING', 'SUCCEEDED', 'FAILED'));
```

不用 `NOT VALID`：历史库里若真有非法值，迁移**应当失败**——宁可升级中断，也不静默保留脏状态。
升级前自查语句：`SELECT DISTINCT status FROM payment_order`。

### 2. 新脚本 `check_status_literals.py`（第 25 个校验脚本）

**R1 定义侧**：按 Flyway 版本号顺序扫描迁移，遇 `DROP CONSTRAINT` 清空该约束取值，遇
`ADD CONSTRAINT ... CHECK (status IN (...))` 覆盖，得到每张表 status 列的**有效域**。
有后端状态枚举的表，域必须与枚举常量集合相等（双向）；无枚举的表进 `NO_ENUM` 白名单，
每张写理由；白名单里的表解析不到、或出现未登记的有 status 列的表，都报错。

**R2 引用侧**：主代码里 `alias.status = 'X'`、`alias.status IN ('A','B')`，以及无别名的
`status = 'X'`、`status IN ('A','B')`，每个取值必须落在该表有效域内。

作用域按三层收，逐层都解析不到就报错（不静默跳过，ADR 0165 的空真约束）：

1. **所在 Java 字符串字面量** —— 一个 `jdbc.sql(...)` 一个字符串，就是一条 SQL，最准；
2. **所在方法体**（大括号平衡切分）—— SQL 由多段字符串拼成时退一层；
3. **豁免清单** —— 只给"方法本身不含表、别名由调用方拼进来"的拼接片段用，逐条写明理由，
   命中不到算豁免失效。当前仅 1 条（`ConsoleQueryRepository.appendStalled`）。

带别名时在作用域里找 `alias → table`，同作用域里一个别名指向两张表直接报错；无别名时取
作用域内**最近**的表定义。多表 SQL 里写无别名的 `status` 本身是 ambiguous SQL、跑不通，
所以"最近"不会撞歧义。

**防空真下限**：CHECK 表数 ≥ 12、字面量处数 ≥ 80、枚举数 ≥ 8、未解析处数必须为 0。

### 3. 为什么作用域不是"文件级"也不是"方法级"

文件级「向前找最近定义」在本仓已被实测证伪：`ConsoleQueryRepository.summarizeChargeStalls` 里的
`i.status = 'OPEN'` 会向上匹配到 `recon_item i`，而它实际是 `invoice i`（同一文件里 `i` 指两张表，
128 处引用交织）。让别名全文件唯一需要改上百处引用，成本不成比例。

方法级也不够：一个方法里常有好几条 SQL（先查订阅再查账单统计），"方法内最近表"会把上一条的表
错配给这一条 —— 实测第一版脚本因此把 22 处 outbox 状态判给了 `merchant_webhook_config`、
把 5 处支付单状态判给了 `manual_review`。

最终用「所在字符串字面量」作首选作用域。过程中还挖出一个更基础的 bug：早期表定义正则强制
"表名 + 别名"，`UPDATE outbox_event\n SET ...` 这种无别名写法整张表根本没被登记，于是无别名
`status` 只能往别处猜。改成"别名可选"后，配合字面量作用域，100 处全部解析正确（逐条人工核对过
映射表）。

### 4. 不做的事

- 不给无枚举的 4 张表（`recon_batch`、`outbox_event`、`merchant`、`merchant_api_key`）硬造枚举：
  它们的写入点很少，为通过检查而建空枚举只增加维护面，价值低于成本。
- 不把状态机文档再抄一遍：白名单与文档的一致性已由 ADR 0164 守住，本轮只补 DB 与 SQL 两个落点。

## 影响

- 迁移：新增 `V38__add_payment_refund_status_check.sql`（纯 DDL，不动数据）。
- 脚本：新增 `scripts/check_status_literals.py`，接入 CI 的 docs job（DDL 与枚举口径属于该 job 的
  静态校验组）。
- Java：不需要改动（当前 40 处字面量全部合法，这一点由新脚本首次运行证明）。
- 契约、前端、观测栈：不改动。

## 已知限制

- 只覆盖列名恰好是 `status` 的列。`settlement_statement_batch.batch_status` 这种换个名字的状态列
  不在覆盖范围。
- `channel_statement` 有 status 列但**既没有 CHECK 也没有枚举**（状态原样来自渠道账单），它的
  字面量无法核对；当前该表没有任何 status 字面量，所以只是白名单占位。若将来开始按 status 过滤
  流水，需要先给它补 CHECK 或枚举。
- 只认 `= 'X'` 与 `IN (...)` 两种写法。`LIKE 'X%'`、`status = :param`、Java 里拼字符串都扫不到；
  100 处之外另有 8 处是 `:status` 参数绑定，天然不可静态校验。
- 拼接式 WHERE 片段（`appendStalled`）靠豁免清单，清单只保证"这处被人工确认过"，不保证它将来
  不会漂移：调用方换成别的 prefix 时脚本看不出来。
- CHECK 只约束「写进 DB 的值」与「SQL 里写的字面量」，无法校验语义：例如把退款成功写成
  `'SUCCEEDED'` 却对应了错误的状态迁移，这仍由 `PaymentStatus` / `RefundStatus` 的白名单守。
- V38 是上锁不是清理：它不修历史脏数据，只在写入时挡住新脏值。
