# 0033 订阅支付方式与自动扣款（M31）

## 状态

已采纳（M31，分三期：M31-1 已交付）

## 背景

M30 把订阅计费做到「出账 → 收款 → 回写 → 逾期」，但整条链路仍靠人：
账单要调用方显式调 `POST /api/invoices/{id}/payments` 才产生支付单，`PAST_DUE` 之后也没有
任何自动恢复手段。ADR [0032](0032-invoice-payment-and-overdue.md) 已明确「真正重试扣款需要
持久化支付方式，另立 ADR」，本文即此决策。

约束条件：

- 合规红线：不得存储卡号、CVV、完整 PAN，只能保存渠道返回的 token
- 已有 `PaymentGateway` 只有下单 / 查单 / 退款 / 关单 / 验签，没有「用 token 离线扣款」的能力
- 订阅与账单暂不挂商户（ADR 0030），自动扣款同样落在默认商户

## 决策

### 1. 支付方式独立成表，订阅不膨胀

新增 `subscription_payment_method`（V16）：

| 列 | 说明 |
|---|---|
| `id` | 支付方式号，`PM-<uuid>` |
| `subscription_id` | 外键到 `subscription` |
| `provider` | 渠道标识，必须已在 `GatewayRegistry` 注册 |
| `token` | 渠道返回的支付方式 token（如 Stripe `pm_…`），**只进不出** |
| `brand` / `last4` / `exp_month` / `exp_year` | 展示用脱敏信息，可空 |
| `status` | `ACTIVE` / `REVOKED` |
| `version` | 乐观锁 |

部分唯一索引 `uk_payment_method_active (subscription_id) WHERE status = 'ACTIVE'`：一个订阅
最多一个有效支付方式，并发绑定由数据库兜底。

`Subscription` 聚合不加字段，与 M30-3 把关联放在 `payment_order.invoice_id` 同一思路：
跨聚合引用只落在表与仓储层，避免为一次绑定改动聚合构造器与全部既有测试。

### 2. 绑定即替换，解绑即失效

- `POST /api/subscriptions/{id}/payment-methods`：校验订阅存在、渠道已注册；同事务内把旧
  `ACTIVE` 置 `REVOKED` 再插入新记录，调用方不需要先解绑
- `GET /api/subscriptions/{id}/payment-methods`：按订阅列出历史，**永不返回 token**，
  只返回 `provider` / `brand` / `last4` / `expMonth` / `expYear` / `status`
- `DELETE /api/payment-methods/{id}`：`ACTIVE → REVOKED`，历史保留可审计；重复解绑返回 204

### 3. 离线扣款：给 `PaymentGateway` 增加带 token 的扣款

`PaymentGateway.charge(ChargeRequest)` 以 `default` 方法加入端口，默认抛
`UnsupportedOperationException`，不强迫所有渠道立刻实现：

```
ChargeRequest(orderNo, amount, token, provider, idempotencyKey)
ChannelCharge(orderNo, channelTradeNo, succeeded, failureCode, rawResponse)
```

- `fake` 渠道实现内存扣款：token 前缀 `fail_` 视为失败，便于测试重试阶梯
- Stripe 适配器用 `PaymentIntent` + `payment_method` + `off_session=true` + `confirm=true`，
  `Idempotency-Key` 取 `idempotencyKey`

### 4. 自动扣款：账单仍是账务主体，每次尝试一张支付单

新增 `SubscriptionChargeJob`（与计费、逾期共用 `yichen.billing.scheduler-enabled`，
独立 cron `charge-cron`，默认每小时）：

1. 扫描 `OPEN` 且 `due_at <= asOf + lead`（`lead` 默认 1 天）的账单
2. 跳过已经到期重试耗尽的账单；同一账单已有 `CREATED` / `PAYING` 在途单时复用，不重复扣款
3. 取订阅的有效支付方式；没有支付方式则跳过并计数（不报错，人工收款仍可用）
4. 建支付单（`idempotencyKey = PAY-<账单号>-A<尝试序号>`）→ 调 `charge`：
   - 成功：回写账单 `PAID`、订阅 `PAST_DUE → ACTIVE`（试用结束首扣也走这条，`TRIALING → ACTIVE`），
     写账本与 Outbox，与 M30-3 回调路径共用同一段回写逻辑
   - 失败：支付单置 `FAILED`，尝试序号 +1，按阶梯 `1 / 3 / 5 / 7` 天（可配）计算下次尝试时间；
     阶梯用尽仍未成功 → 订阅 `PAST_DUE`，账单保持 `OPEN` 等待人工或后续补扣
5. 指标：`yichen.billing.charge.succeeded` / `failed` / `skipped` / `exhausted`

尝试序号不落新表：按 `payment_order` 上 `invoice_id` 的 `FAILED` 计数推导，账单不需要新增
「尝试次数」字段，Invoice 聚合保持不变。

### 5. 状态机不变

- 账单仍是 `DRAFT → OPEN → PAID / VOID`，失败尝试不改变账单状态
- 订阅仍是 `TRIALING → ACTIVE → PAST_DUE → ACTIVE / CANCELED`，自动扣款只是把这两个
  迁移的触发者从人工换成任务
- 支付方式状态新增 `ACTIVE → REVOKED` 一条，需要同步 `docs/state-machine.md`

## 三期拆分

| 期 | 内容 | 状态 |
|---|---|---|
| M31-1 | 支付方式落库、绑定 / 查询 / 解绑 API、安全过滤器与契约 | 已交付 |
| M31-2 | `PaymentGateway.charge`、`SubscriptionChargeJob`、重试阶梯、指标 | 计划中 |
| M31-3 | 控制台展示扣款尝试、手动重扣、运维文档与告警 | 计划中 |

## 后果

- 订阅计费具备无人值守闭环的前提：只要渠道支持 token 扣款，到期账单可自动收款
- 支付方式只存 token，满足合规红线；查询接口不返回 token，避免二次泄露
- 一个订阅只保留一个有效支付方式；多支付方式（备用卡、按币种选择）留待真实需求
- 重试阶梯与耗尽后的处置（`PAST_DUE` 停留、人工介入或取消）是策略而非状态机，可调参不改模型
- 自动扣款仍归默认商户，多商户计费上线时需要连带改造
