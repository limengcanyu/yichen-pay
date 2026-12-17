# 0032 账单收款：账单与支付单双向关联、回写与逾期

## 状态

已采纳（M30-3）

## 背景

M30-1 能出账单、M30-2 能自动续期出账，但账单停在 `OPEN`：没有把它们变成支付单的入口，
支付成功也不会回写 `PAID`，逾期没有动作。ADR [0030](0030-subscription-billing-scope.md)
把 M30-3 定为「按账单创建支付单、支付成功回写 `PAID`、逾期标记 `PAST_DUE`，
账单与支付单双向可追溯」。

支付单已有 `merchant_order_no` + `idempotency_key` 的唯一约束与预占语义，账单只存了
`payment_order_id` 一个方向。要在回调里找到账单，必须有支付单 → 账单的关联。

## 决策

### 1. 关联落在 `payment_order.invoice_id`，双向可查

- 新列 `payment_order.invoice_id`（V15，可空，外键到 `invoice`）
- 账单侧继续用已有的 `payment_order_id`，支付成功时回写
- 支付单聚合 `PaymentOrder` **不加字段**：关联只在表与仓储层，与 `merchant_id` 的处理方式一致，
  避免为一个跨聚合引用改动领域模型的构造器与全部测试
- 加部分唯一索引 `uk_payment_invoice_active`：`invoice_id IS NOT NULL AND status IN ('CREATED','PAYING')`
  同一账单最多一张在途单

### 2. 创建账单支付单：在途单复用，失败后可重开

`POST /api/invoices/{id}/payments`：

- 账单必须 `OPEN`，否则抛 `InvoiceNotPayableException` → 409
- 已有 `CREATED` / `PAYING` 的支付单时直接返回该单号，不新建
- 没有在途单时新建支付单：`merchantOrderNo = 账单号`，`idempotencyKey = PAY-<账单号>-<随机后缀>`。
  幂等键带随机后缀是为了让失败单（`FAILED`）不占用账单的幂等键，账单可以重新发起收款；
  重复请求靠「在途单查询 + 部分唯一索引」收敛，不靠幂等键
- 金额与币种取账单，不接受调用方覆盖；不传 `merchantId`，落到默认商户
- 订阅与账单暂不挂商户（M30 已知缺口），因此账单支付单也归默认商户

### 3. 支付成功在同一事务内回写 `PAID`

回调成功分支里，支付单 `markSucceeded` 之后：

- 按 `payment_order.invoice_id` 找账单，只有 `OPEN` 账单才 `markPaid(paymentOrderId)`
- 账单已是 `PAID` / `VOID` 时跳过并记日志，重复通知保持幂等
- 仍在支付单回调的同一事务内完成，账单状态与 payment 状态不会分出两个真相

支付失败不回写账单：账单保持 `OPEN`，等调用方重新发起或等待逾期。

### 4. 逾期：扫描 `OPEN` 且已过 `due_at` 的账单，把订阅置为 `PAST_DUE`

- 新增 `InvoiceOverdueJob`，与计费任务共用 `yichen.billing.scheduler-enabled` 开关，
  在计费任务之后以独立 cron 触发（`yichen.billing.overdue-cron`，默认 03:00）
- 只处理账单对应的 `ACTIVE` 订阅；`TRIALING` / 已 `PAST_DUE` / `CANCELED` 跳过
- 不改账单状态：账单没有 `OVERDUE` 状态，逾期语义落在订阅上，账单仍是 `OPEN` 可收款
- 指标 `yichen.billing.overdue`；单次运行受 `batch-size × max-batches` 限制
- 可重跑：订阅已是 `PAST_DUE` 时跳过，不产生重复状态迁移

### 5. 不影响既有支付链路

- `createPayment(command)` 保持不变，内部委托到 `createPayment(command, invoiceId=null)`
- 支付单表新增列可空，历史数据与既有接口、SDK、控制台查询都不受影响
- 退款不参与账单：账单一旦 `PAID` 不回退，退款按支付单走既有流程，账单侧留待后续决策

## 后果

- 账单可以从 `OPEN` 走到 `PAID`，订阅计费形成闭环（出账 → 收款 → 回写）
- 逾期只是订阅状态，不自动取消、不自动重试扣款；真正重试扣款需要持久化支付方式，另立 ADR
- 账单支付单归默认商户：多商户计费上线前，控制台看不到账单收款，需在 M30 之后补齐租户模型
- 部分支付不支持：账单金额必须一次付清，分期或部分收款没有入口
