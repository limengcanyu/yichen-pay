# ADR 0176：字面量状态域的取值必须显式声明，扫描降级为存在性反证

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M128
- 相关：ADR 0174（状态列以建表 CHECK 为单一来源）、ADR 0175（值域扩到全部带 CHECK 的列）、
  ADR 0155（状态取值与前端标签双向一致）、ADR 0168（契约枚举溯源到取值域）、ADR 0121（契约子集必须写明理由）

## 背景

`check_status_labels` 的 `DOMAINS` 里有一类域标着 `rule: "literals"`：取值不是从 Java 枚举读，
而是把源文件（或整个目录下的所有 `.java`）里所有大写蛇形字符串扫出来当域。这个做法在只有一两个
状态常量时省事，但它把「域」定义成了「这个文件里恰好出现过的大写词」，于是域会随文件里任何
无关内容漂移，而三条下游守卫（前端标签覆盖、契约枚举溯源、前端字面量联合）都把这个漂移过的集合
当成权威。

### 缺口一：域里缺了 DB 允许的值，多了 DB 不允许的值

`ReconBatchStatus` 扫描 `ReconciliationServiceImpl.java`，得到 `{COMPLETED, SUCCEEDED}`。而建表约束是：

```sql
CONSTRAINT ck_recon_batch_status CHECK (status IN ('COMPLETED', 'FAILED'))
```

两个方向都错：

- 域里**没有 `FAILED`**：将来批次真的落一条失败行，前端标签表不会被告知要补标签，契约也不会被要求给出枚举；
- 域里**多出 `SUCCEEDED`**：那是同文件里支付回调的状态词，与批次无关。契约里任何一处写成
  `enum: [SUCCEEDED]` 都会被这个脏域判为合法。

`SUCCEEDED` 能进来，是因为 `literal_values` 只做「取大写串」，不区分这个串是状态、是 SQL 关键字、
还是邻域枚举名。

### 缺口二：来源写的是目录，域等于这个目录里所有大写词的并集

`ReconStatementStatus` 的 `source` 是 `app/reconciliation`——一个目录。它扫出来的是该目录下全部
`.java` 里全部大写串的并集。而这个域对应的表 `recon_statement` **在迁移里不存在**，
后端也没有同名枚举：这个域是凭空的。它的每一条校验都在比较两个都不存在的东西。

### 缺口三：一个文件里两种语义被合成一个域，第三种无关语义也混进来

`MonthStatementStatus` 扫描 `SettlementMonthStatementServiceImpl.java`，得到一个 11 元的集合，
里面同时有：

- 漂移自检结论 `MATCH` / `DRIFT` / `GONE`（月报与当期口径比对）；
- 出单覆盖判定 `COVERED` / `MISSING` / `MULTI_VERSION` / `EXTRA`（这个月该出几张单）；
- 重跑结果 `CREATED` / `REUSED` / `SKIPPED` / `FAILED`（幂等分支的返回值，压根不是状态）。

契约里这三组分别以 `enum: [MATCH, DRIFT, GONE]`、`enum: [MISSING, MULTI_VERSION, EXTRA, COVERED]`
出现在两个不同的 schema 上。它们本应是两个域，现在被一个脏域同时「覆盖」，等于两组都没被守。

### 缺口四：`AgingBucket` 的域里混着整个 SQL 文件的词

`AgingBucket` 扫描 `ConsoleQueryRepository.java`（含全部控制台查询 SQL），域变成
`{CREDIT, D1_3, D3_7, DEBIT, GT_7, JOIN, LT_1D, PAYMENT, REFUND, SETTLEMENT}`。
`JOIN` 是 SQL 关键字，`DEBIT` / `CREDIT` 是记账方向，`PAYMENT` / `REFUND` 是单据类型。
真实取值只有四档 `LT_1D` / `D1_3` / `D3_7` / `GT_7`。契约 `enum: [LT_1D, D1_3, D3_7, GT_7]`
落在这个十元集合里被判「合法子集」，而只要有人在账龄 SQL 里多写一个大写词，域就再扩一格。

### 缺口五：同一份域有两个加载器，第二个不看规则

`check_contract_enums` 的文档写着「状态域定义直接复用 `check_status_labels.py`，避免两处维护两份
取值清单」，但它的 `load_domains` 是把 `DOMAINS` 重新遍历一遍：`rule == "enum"` 读枚举，
**其余一律扫字面量**。于是只要 `DOMAINS` 里出现第三种规则，契约侧就会把它的 `source` 重新扫成
噪音集合——域的定义方式改了，第二个加载器不知道。这一轮把 `MerchantStatus` 改成读 CHECK 后，
契约侧立刻把它的域算成 5 个（`ACTIVE` / `SUSPENDED` + 三个审计资源名），并据此报出两条
「契约少了 API_KEY」的假缺口。

### 缺口六：前端有一张状态标签表，后端那个取值域从来没有名字

`SettlementListView.vue` 的 `BATCH_STATUS_LABELS` 给 `CREATED` / `REUSED` / `SKIPPED` / `FAILED`
配了四个中文标签，这是批量出单逐户结果。后端这四类结果只写在
`SettlementMonthStatementServiceImpl` 的三个分支与 `catch` 里，外加 `BatchItem` 的 javadoc，
**没有枚举、没有域、也没有进 `DOMAINS`**。这两个键此前能通过校验，纯粹是因为它们恰好落在
`MonthStatementStatus` 那个脏域的 11 元集合里——脏域顺手替一个真实域做了担保。

## 决策

### 一、域只有三种定义方式：enum / check / explicit

- `rule: "enum"`：Java 枚举常量，不变。
- `rule: "check"`：**新增**。取值来自建表 CHECK，通过 `check_column_domains.parse_check_domains()`
  取，键是 `(表, 列)`。同一份值域只在一处声明（迁移），脚本读它。
- `rule: "explicit"`：**新增**。域里直接写出 `values` 清单，并用 `reason` 说明「谁决定这些取值」——
  通常是查询层 `CASE` 或 `List.of(...)` 投影，没有列承载，也就没有 CHECK 可读。
- `rule: "literals"`：**废除**。不再有「扫文件当域」的域。

### 二、扫描降级为存在性反证

`check` 与 `explicit` 域仍需要一个 `source`，但语义反转：

- 域（权威取值）= CHECK 或显式清单；
- `source` 里的大写串只用来证明「清单里的每个取值真的被用过」——清单写了代码从不产生的死值要报错；
- `source` 里多出来的词**不进域**，也不参与任何比对。

CHECK 里可能有代码当前不写的预留值（`recon_batch.status` 的 `FAILED`）。这类值单独登记成
`reserved`，并写明理由，双向校验：

- 预留值必须落在域里，否则预留无效；
- 预留值必须**真的没有**出现在 `source` 里——代码一旦开始写它，预留就失效、必须转成正常取值。
  这比原来的 `exclude` 更强：`exclude` 只擦噪音，`reserved` 是一个会自己过期的声明。

这样 `JOIN`、`SUCCEEDED` 这类噪音再也无法改写域，而「清单与代码脱节」这个真问题仍然被守。

### 三、四个域改读 CHECK，一个域删除，一个域拆成两个，一个域补上名字

| 域 | 原 | 现 | 说明 |
|---|---|---|---|
| `OutboxStatus` | literals @ PayMetrics | check @ `outbox_event.status` | 值不变（4 个），来源从指标类搬到约束 |
| `MerchantStatus` | literals @ ConsoleMerchantController + 3 条 exclude | check @ `merchant.status` | 值不变（2 个），`exclude` 机制随之删除 |
| `ManualReviewConclusion` | literals @ 常量类 | check @ `manual_review.conclusion` | 值不变（4 个） |
| `ReconBatchStatus` | literals @ Service | check @ `recon_batch.status` | **域修正**：`{COMPLETED,SUCCEEDED}` → `{COMPLETED,FAILED}` |
| `ReconStatementStatus` | literals @ 目录 | **删除** | 表不存在、枚举不存在、契约不引用，域是凭空的 |
| `MonthStatementStatus` | literals @ Service | 拆 `MonthCoverageStatus` + `MonthDriftStatus` | 各 4 值 / 3 值，explicit |
| `AgingBucket` | literals @ 大 SQL 文件 | explicit | 四档，reason 指向账龄分档 `CASE` |
| `MonthBatchOutcome` | **不存在** | 新增 explicit | 四值 `CREATED`/`REUSED`/`SKIPPED`/`FAILED`，补上缺口六里那个没名字的域 |

拆出的两个月报域都标 `coverage: "advisory"`：它们的取值由查询投影决定，不要求控制台有标签，
但仍参与「契约枚举必须能溯源」与「前端键必须存在」的正向校验。`MonthBatchOutcome` 标 `required`：
控制台逐户展示这四种结果，后端再加一种而前端没标签就是用户直接看到英文码。

### 四、契约侧的连带修正

`check_contract_enums` 改为直接调用 `check_status_labels.load_domains()`，**不再自己遍历 DOMAINS**：
第二个加载器是缺口五的成因，只要它还在，任何新规则都会被它悄悄降级成扫描。它自己只保留
`EXTRA_DOMAINS`（`SettlementBatch.ItemKind`，core 里的嵌套枚举）。

域修准后契约侧的变化：

- 判定范围从「只看 required 域」扩到全部域。上一版剔除 advisory 的理由是「字面量来源不纯、
  比一比只会误报」——`literals` 废除后这个前提消失，advisory 只是「不要求控制台配文案」；
- `enum: [LT_1D, D1_3, D3_7, GT_7]` 从「脏域的子集」变成「等于 `AgingBucket`」；
- `enum: [MATCH, DRIFT, GONE]` 与 `enum: [MISSING, MULTI_VERSION, EXTRA, COVERED]` 首次各自有域可对；
- 批量出单的四值枚举与新增的 `MonthBatchOutcome` 精确相等；
- 新增两条豁免：`enum: [COMPLETED]`（`BatchSummary.status`）是 `ReconBatchStatus` 的真子集——
  批次在事务里落库，失败即回滚、不留行，`FAILED` 是 CHECK 预留值；
  `enum: [AMOUNT_MISMATCH, CHANNEL_ONLY, LOCAL_ONLY, STATUS_MISMATCH]` 是 `DiffType` 的真子集——
  `MATCHED` 是「没有差异」，不会建工单、也不该出现在差异查询的可选值里。后者此前一直存在，
  但因为判定范围只覆盖 required 域而从未被看到。

### 五、防空真

- `MIN_CHECK_DOMAINS = 4`、`MIN_EXPLICIT_DOMAINS = 4`：两类新规则的域数不能塌成 0；
- 每个 `check` 域必须真的解析到一列非空 CHECK，解析不到直接失败（不允许静默退化成空域）；
- 每个 `explicit` 域必须至少有一个取值在 `source` 里命中（存在性反证不能全部落空）；
- 规则名只允许 `enum` / `check` / `explicit`，写错直接失败（不允许出现「没人认识的规则被当成默认分支」）；
- `MIN_DOMAINS` 保持 14（域数从 19 变成 20：删 1、拆出 2、新增 1……净 +1）。

### 六、不做的事

- 不把「契约 enum ↔ 全部后端枚举」做成自动配对：ADR 0168 已试过按取值集合自动配对，
  多个域取值相同（`PAYMENT`/`REFUND` 同时是单据类型、结案对象、对账单行类型），自动配不出唯一解，
  上一轮因此退回「按名字显式声明」。本轮只修域的来源，不扩这个范围。
- 不给 `explicit` 域加「必须与代码字面量完全相等」的双向约束：那会退回本轮要废除的行为，
  代码里新增一个取值应该由 `source` 的**人工确认**驱动，而不是由正则扫出来自动改域。

## 影响

- 修正一个真缺口：`ReconBatchStatus` 现在含 `FAILED`、不再含 `SUCCEEDED`。今后任何把批次状态写成
  `SUCCEEDED` 的契约或代码都会被报出来。
- 删除一个凭空域，`DOMAINS` 少一个永远为真的校验。
- 补上一个从未有名字的真实域（`MonthBatchOutcome`），前端那四个标签键从此有出处。
- 契约侧判定范围从 56 处枚举扩到 69 处，豁免从 4 条增到 6 条（新增的两条都是真子集，此前一处
  因判定范围、一处因脏域而看不见）。
- 合并同一份域的两个加载器：此后改 `DOMAINS` 的规则，契约侧不会再有第二套理解。
- `exclude`（逐条豁免噪音字面量）机制整体删除：它是为 `literals` 的噪音服务的，`literals` 没了它就没有存在理由。
- 三个校验脚本随之调整：`check_status_labels`（域定义与加载）、`check_enum_sources`（`x-enum-source` 的理由文案）、
  `check_contract_enums`（新增一条豁免）。

## 已知限制

1. `rule: "check"` 只覆盖「值域上锁在迁移里」的域。没有 CHECK 的列（`channel_statement.status`）仍走
   ADR 0175 的 `NO_CHECK` 白名单，不在本轮的 check 域里。
2. `explicit` 域的存在性反证只证明「这个值在 `source` 文件里出现过一次」，不证明「它出现在正确的分支上」，
   也不能阻止清单里多写一个恰好也在该文件出现过的噪音词（`AgingBucket` 的 `values` 若写成 `JOIN`，
   反证照样通过，因为 SQL 里确实有 `JOIN`）。取值本身对不对仍靠人工审 ADR 与测试。
3. `MonthCoverageStatus` / `MonthDriftStatus` / `MonthBatchOutcome` 的 `source` 是同一个文件：三处共用来源，
   一处重命名会让三条反证同时失效，报错信息会给出文件名与缺失取值，但不会指出该改哪个分支。
4. `recon_batch.status` 的 `FAILED` 由 `reserved` 声明为预留值，脚本只保证「代码没写它」。
   将来真要记录失败批次，需要在同一个事务外补一条 `FAILED` 行并删掉这条 `reserved`，
   属于新的组件。
5. `legacy` 的 `MonthStatementStatus` 域名在外部没有引用（前端与契约都不用它当键），所以本轮直接改名拆分，
   不做别名过渡。
