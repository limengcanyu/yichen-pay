# ADR 0089：巡检补「孤儿凭证」方向（M61-2）

- 状态：已采纳
- 日期：2026-12-22
- 相关：ADR 0063（逐笔一致性巡检）、ADR 0064（巡检控制台页面）、ADR 0077（运营总览）、ADR 0088（巡检定时化）

## 背景

M49 的巡检是**从业务单出发**的：取最近 N 条成功支付单 / 退款单，按凭证号规则 `LEFT JOIN` 凭证，
再判断缺失、不平、金额不符。这解决了「单据说钱到了，凭证记了吗」。

但它有一个结构性的盲区：**反方向查不到**。如果 `payment_order` 里的一行被误删（迁移脚本写错条件、
手工修数、级联删除），凭证 `JE-PAY-<单号>` 仍然在账本里：

- 单据列表看不到（单没了）
- 对账看不到（对账比的是单据与渠道流水）
- 运营总览看不到（总览的账本块复用同一个从单据出发的巡检）
- M61-1 的定时巡检也看不到（同一份 SQL）

结果是账本里多出一笔钱、其他所有视图一致地「看起来正常」。这是「钱不能算错」这个定位下最危险的一类
静默故障，因为**账面余额与业务事实的偏差没有任何一处会报出来**。

## 决策

### 1. 新增第四类差异 `ORPHAN_ENTRY`，从凭证出发扫描

`LedgerIntegrityIssue` 增加 `ORPHAN_ENTRY`，语义是「凭证存在，对应的业务单不存在」。

扫描方向与前三条相反：从 `journal_entry` 出发，用凭证号前缀剥出单号，`LEFT JOIN` 业务单，
业务单 `IS NULL` 即孤儿。

```
entry_no = 'JE-PAY-' || payment_order.id      -- 记账端规则（PaymentPosting）
entry_no LIKE 'JE-PAY-%' AND payment_order.id IS NULL   -- 孤儿判定
```

前缀仍取 `PaymentPosting.PAYMENT_ENTRY_PREFIX` / `REFUND_ENTRY_PREFIX` 常量，单号用
`substring(entry_no FROM length(prefix) + 1)` 剥出，**不写死偏移量 7 / 10**：常量改了一次偏移量就错位。

### 2. 枚举顺序：`ORPHAN_ENTRY` 放在最后

前三条的顺序即判定顺序（ADR 0063：缺失必须先于不平、不平必须先于金额不符），这个约束只作用于
**单据侧**的三条。`ORPHAN_ENTRY` 与它们不共享判定路径（不是同一张单据的三个分支），放在末尾不会破坏
既有顺序语义，也让 `byIssue` 的数组顺序保持稳定（前三项位置不变，前端 M49-2 的布局不受影响）。

### 3. `byIssue` 从 3 项变 4 项，前端必须同步

`ConsoleViews.LedgerIntegrityView.byIssue` 按枚举全量返回（0 也在），因此自动变四项。这是控制台内部的
视图结构，不在 `docs/openapi.yaml`（该文件只覆盖开放 API），`OpenApiContractTest` 不受影响。

前端 `LedgerIntegrityView.vue` 的 `ISSUES` 常量与 `ISSUE_META` 必须同步加第四项：`ISSUE_META` 查不到
key 时不报错（`?? issue` 兜底），但会显示英文枚举名且没有配色，等于静默降级——所以这是一次**必须一起改**
的改动，不能只发后端。

### 4. 孤儿凭证不参与商户切片

凭证没有 `merchant_id`（ADR 0063 决定不加业务外键），孤儿凭证无法归属到任何商户。因此
`ledgerIntegrity(merchantId, limit)` 在 `merchantId != null` 时**跳过孤儿扫描并返回 0**，而不是把全平台的
孤儿凭证塞进某个商户的视图。控制台巡检端点与运营总览的管理员视图都传 `null`，能看到孤儿；商户视图看不到，
这是刻意的不对称。

### 5. 视图新增 `checkedEntries`：扫了多少条凭证

孤儿扫描的覆盖面与单据数不是一回事。`checkedPayments` / `checkedRefunds` 是单据数，新增 `checkedEntries`
是**匹配凭证号前缀的凭证条数**——它回答「账本里有多少条钱相关的凭证被看过了」。

只报 `ORPHAN_ENTRY` 计数不给分母，就无法区分「没有孤儿」和「压根没扫凭证」（ADR 0063、0088 的老坑）。
`checkedEntries = 0` 且 `totalFindings = 0` 同样是可疑状态。

### 6. 孤儿凭证的 `expectedAmountMinor` 为 0

差异行的 `expectedAmountMinor` 语义是「单据应记金额」，单据不存在时为 0；`actualAmountMinor` 是凭证借方
合计。这样前端「应记金额 0 / 凭证借方 10000」一眼就能看出是「账上有、单没了」，与 `MISSING_ENTRY`
（应记 10000 / 借方 0）方向相反，不需要额外的说明字段。

### 7. 前端孤儿行不可点

`orderType` 仍用 `PAYMENT` / `REFUND` 表示凭证属于哪条链，`orderId` 是被剥出的单号——**它指向的单据不存在**，
跳详情页必然 404。因此 `LedgerIntegrityView.vue` 对 `issue === 'ORPHAN_ENTRY'` 的行渲染纯文本单号，
不给链接。让用户点进一个 404，比不给链接更糟。

## 不做

- 不自动删除孤儿凭证：删除账本行是不可逆的资金动作，判定依据是「业务单不存在」，而业务单本身可能只是
  被误删，先删账本会把「可以恢复单据」的情况变成不可恢复
- 不做全库孤儿扫描：与 ADR 0088 决策 6 同一理由，按 `journal_entry.created_at DESC` 截取最近 N 条
- 不在运营总览单列孤儿数：总览的 `findings` 已包含孤儿（`totalFindings`），红不红已经正确；
  再拆一格会把首页从「有没有事」引向「哪一类事」，那是巡检页的职责

## 后果

- 巡检从「单据 → 凭证」单向变成双向：缺凭证、孤儿凭证都能报
- `LedgerIntegrityView` 多一个 `byIssue` 项与一个 `checkedEntries` 字段；前端类型、页面、spec 同步
- 运营总览的账本块数字口径不变（仍是 `totalFindings`），但含义扩大了：现在也包含孤儿
- 已知限制：孤儿判定依赖凭证号前缀与业务单号的一一对应；若未来出现同一单号对应多张凭证（如补账凭证
  `JE-PAY-<单号>-ADJ`），前缀规则需要重新设计，届时 `substring` 剥出的「单号」会变成
  `<单号>-ADJ` 而误报孤儿——这条约束与 ADR 0063 的「凭证号规则变更必须同步巡检」是同一处
