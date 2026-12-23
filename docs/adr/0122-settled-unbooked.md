# ADR 0122：线下已了结的账本留痕核对

## 状态

已采纳（M80）

## 背景

M49 的账本一致性巡检按三条链（支付 / 退款 / 结算）比对单据与凭证，判 `MISSING_ENTRY` /
`UNBALANCED_ENTRY` / `AMOUNT_MISMATCH`。它的扫描面是**成功单据**：

```sql
WHERE po.status IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED')   -- 支付
WHERE ro.status = 'SUCCEEDED'                                        -- 退款
```

这是对的：只有成功的单才该有凭证。问题在于 M77 结案的单**恰恰都不是成功状态**——它们停在
`PAYING` / `PROCESSING`，于是整批人对「我已经处理过了」的单落在巡检视野之外。M79 之后更彻底：
`CHANNEL_ABSENT` 与 `MANUAL_SETTLED` 被定为终局，单据退出全部自动重放（ADR 0121），从这一刻起
没有任何机制会再碰它们。

于是出现一个完全静默的缺口：

- 运营在结案时说 `MANUAL_SETTLED`——语义是「这笔资金我已经在系统外处理完了」（打款、线下退款、
  冲掉）。这是四个结论里唯一声称**资金真实变动过**的一个。
- 但账本上这张单可能一个分录都没有：凭证号 `JE-PAY-<单号>` / `JE-REFUND-<单号>` 查无此条。
- 结论：人认为钱已经处理完，系统账上这笔钱不存在，且没有人会再来追。

这不是「记录不全」，而是本项目的核心命题「钱不能算错」被绕过的那条缝：`MANUAL_SETTLED` 只写了
一句人的判断，没有任何一处要求这个判断在账上留下痕迹。

## 决策

### 1. 只核对 `MANUAL_SETTLED`

四个结论里只有一个声称资金动过，缺口判定必须跟着这个语义走，否则天天误报：

| 结论 | 账上该有凭证吗 | 是否算缺口 |
|---|---|---|
| `MANUAL_SETTLED` | 该有（资金已动） | **是** |
| `CHANNEL_ABSENT` | 不该有（渠道确认没这笔） | 否：永远没有，算进来就是永远报警 |
| `CHANNEL_CONFIRMED` | 等回写后才有 | 否：不是终局，收敛路径是重放，归 M49 成功链 |
| `OTHER` | 不确定 | 否：没有语义可依，不猜 |

### 2. 不新增端点，扩既有台账

台账（ADR 0120）已经是「按结案记录组织」的唯一视图，缺口是它的一个切片，不是新队列：

- `GET /api/console/manual-reviews?unbooked=true`：只返回「生效 + `MANUAL_SETTLED` + 无凭证」的行，
  可与既有 `targetType` / `merchantId` / 时间过滤叠加。
- 每行加 `hasLedgerEntry`：不筛时也能在台账上直接看出「这条结案在账上有没有落点」。
- `GET .../summary` 多一个数 `settledUnbooked`：缺口规模本身要能一眼看到，否则只有点进过滤才知道。

### 3. 凭证号规则复用记账端常量

`PaymentPosting.PAYMENT_ENTRY_PREFIX` / `REFUND_ENTRY_PREFIX`（`JE-PAY-` / `JE-REFUND-`）是记账时
拼凭证号的同一处来源，M49 巡检也用它。这里同样引用常量、不写字面量：写死会造出第二套规则，
一旦记账前缀改了，巡检与核对会一起静默失效。

支付与退款共用一行模型，所以两个 `LEFT JOIN journal_entry`（`jp` / `jr`）分别按
`mr.target_type` 挂上去，`COALESCE(jp.entry_no, jr.entry_no) IS NOT NULL` 就是 `hasLedgerEntry`。

### 4. 只回答「有没有」，不回答「该补什么」

接口不提供补账、不生成调整凭证、不判断「线下处理是否等价于某笔资金动作」——补账属于人的决定，
自动补账会把一句备注直接写进账本（同 ADR 0070 与 M54 对「不自动平账」的一贯取舍）。

### 5. 商户切片沿单据，只读不写审计

与台账其余字段一致：支付走 `payment_order.merchant_id`，退款走 `refund_order → payment_order`。
查询不改数据，不写审计。

## 后果

**好的一面**

- `MANUAL_SETTLED` 从「一句备注」变成有代价的结论：按下去之后台账会持续把这张单列在「账上无凭证」
  里，直到有人真的在账上留下痕迹，或者撤销结案。
- M49 的巡检视野被补上：成功单走巡检，非成功但人已了结的单走这里，两者合起来覆盖「该有凭证的单」。

**代价**

- 如果线下处理本来就**不需要**系统记账（比如渠道确认没这笔、只是把本地单作废），运营应该选
  `CHANNEL_ABSENT` 而不是 `MANUAL_SETTLED`。这层区分靠结案对话框的后果说明传达（ADR 0121 已加），
  系统不做二次校验——它判不了「线下到底做了什么」。
- 缺口数不会自己降下来，只有补账或撤销结案能让它降。这是要的：它是工作清单，不是健康度分数。

## 验证

- `ConsoleManualReviewUnbookedIntegrationTest`：`MANUAL_SETTLED` 无凭证 → `unbooked=true` 命中、
  `hasLedgerEntry=false`、汇总 `settledUnbooked` 计数正确；补一张手工凭证（`JE-PAY-<单号>`）后
  不再命中且 `hasLedgerEntry=true`；`CHANNEL_ABSENT` 无凭证**不**计入缺口；撤销结案后缺口消失。
- 前端 `ManualReviewLogView.spec.ts`：汇总第五格显示缺口数、点击切到 `unbooked` 过滤、
  行内「未入账」徽标只在 `hasLedgerEntry=false` 且 `MANUAL_SETTLED` 时出现。
