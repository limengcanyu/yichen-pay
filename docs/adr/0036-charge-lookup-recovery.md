# 0036 扣款结果未知的只能读回查（M32-2）

## 背景

ADR 0035 用「原幂等键重放」把 `PAYING` 的扣款单压到 10 分钟到 24 小时内自动收敛，但留下两个盲区：

1. 超过 24 小时：Stripe 幂等键已过期，重放会变成一次新的扣款请求，不能再用重放
2. 缺少支付方式引用：历史单或支付方式被删，没有 token 也无法重放

这两类单目前只能人工去渠道后台核对，Gauge `yichen.billing.charge.unknown.parked` 一涨就得有人盯着。

M7 已经落库渠道流水（`channel_statement`）并按业务日对账，看起来可以直接拿流水匹配这些单，
但**匹配不上**：Stripe `balance_transactions` 里的 `source` 是 Charge，只能带出 `payment_intent`，
本地这张单恰好还没拿到 `pi_...`（拿不到才叫结果未知）。剩下的线索只有金额、币种和时间窗，
用它去猜「哪条流水是这张单」等于用金额赌身份，一个错配就是账实不符，不接受。

## 决策

给 `PaymentGateway` 增加**只读**的按业务单号回查能力，用渠道侧自己记录的关联字段反查，不做金额匹配。

### 1. 端口

```java
default Optional<ChannelCharge> queryCharge(String orderNo) {
    return Optional.empty();
}
```

- 返回 `Optional.empty()` 表示「渠道没有这张单的记录，或渠道不支持回查」，语义是**仍然未知**，不是失败
- 与 `charge()` 的区别：不发起扣款、不需幂等键、不会改变渠道状态，调用多少次都安全
- 与 `query(channelTradeNo)` 的区别：那条路径要已知渠道交易号，这里恰恰不知道

### 2. Stripe 实现

扣款时已经写了 `metadata[orderNo]`（ADR 0033），所以用 PaymentIntent Search 反查：

```
GET /v1/payment_intents/search?query=metadata['orderNo']:'PO-xxx'&limit=1
```

状态映射：

| Stripe `status` | 本地结论 |
|---|---|
| `succeeded` | 成功，`channelTradeNo` 取 `pi_...` |
| `canceled` | 失败 |
| `requires_payment_method`（带 `last_payment_error`） | 失败，失败码取 `decline_code` / `code` |
| `processing` / `requires_action` / `requires_confirmation` | 仍未知 |
| 搜索无结果 | 仍未知 |

Search 索引有分钟级延迟，而本任务的入口条件是「安静 10 分钟以上」，不会早于索引可用。

### 3. 收口策略

`ChargeUnknownResolveJob` 分两段处理，都只读或幂等：

- 窗口内（`resolve-after-seconds` ~ `resolve-window-seconds`）：仍走 ADR 0035 的原幂等键重放，
  因为它能顺带把「渠道侧还没建单」的单推进到终态；重放不可行（缺支付方式、渠道不支持免密扣款）
  时由 `settleUnknownCharge` 内部回退只读回查，调用方无感知
- 窗口外（`parked`）：只做只读回查，**永不重放**，避免幂等键过期后重复扣款

回查拿到确定结果后与重放共用同一回写路径：成功走 `applyNotification`（账本 + 账单 `PAID` + 订阅恢复），
失败走 `failCharge`。回查仍无结论的单保持 `PAYING`，继续计入 `parked`。

新增 `PaymentApplicationService.recoverUnknownCharge(String paymentOrderId)` 与
`SettlementOutcome` 复用（`SUCCEEDED` / `FAILED` / `STILL_UNKNOWN` / `SKIPPED` / `UNRESOLVABLE`）。

### 4. 指标

不新增计数器：回查收敛与重放收敛是同一件事，都计入既有的 `unknown.succeeded` / `unknown.failed`，
再拆一个口径只会让看板更难读。Gauge `yichen.billing.charge.unknown.parked` 改为**每轮处理完再算**，
回查收敛的单当轮就从这个数里消失。

## 不做的事

- 不用 `balance_transactions` 做金额 + 时间窗匹配：无法证明是哪张单，错配比留悬置更糟
- 不给 `PaymentGateway` 加「按金额查」的通用方法：这就是在鼓励猜
- 不删除、不改状态机：`PAYING → SUCCEEDED / FAILED` 仍是全部可能的迁移

## 后果

- 24 小时窗口外、缺支付方式的单也能自动收敛，`parked` 只剩「渠道确实没有这张单的记录」一类
- 每轮多一次只读 API 调用（每单一次），批次上限 20，成本可忽略
- Stripe Search 的索引延迟意味着回查通常比真实扣款晚 1 分钟左右看到结果，不影响正确性
- 渠道不支持回查（`queryCharge` 返回空）时行为与 ADR 0035 完全一致，是纯增量
