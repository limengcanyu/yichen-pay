# ADR 0060：扣款停滞原因归因（M47-2）

- 状态：已采纳
- 日期：2026-12-20
- 相关：ADR 0033（自动扣款与阶梯）、ADR 0034（扣款尝试与手动重扣）、ADR 0039（逾期收口）、
  ADR 0058（暂停冻结扣款）、ADR 0059（暂停可见性）

## 背景

M46-2 之后，一张 `OPEN` 账单停在原地不再扣款，至少有五种可能：

1. 订阅 `PAUSED`，扣款被冻结，等人恢复；
2. 订阅没有 `ACTIVE` 支付方式，扣款任务直接跳过；
3. 上一笔扣款结果未知，`PAYING` 在途，等对账收口；
4. 失败后还在重试阶梯的等待期里（`retry-delays-days` 默认 1/3/5/7 天）；
5. 阶梯已耗尽，订阅已转 `PAST_DUE`，需要换卡或人工处理。

M47-1 只透出了订阅状态，运营能认出第 1 种，其余四种在页面上都长一个样：一行 `FAILED` 尝试，
点「重扣」可能成功、也可能被 409 拒。判定规则散落在 `SubscriptionChargeJob.attempt` 里，
运营只能靠猜或翻日志。

## 决策

### 1. 新增 `ChargeStallReason` 枚举与 `ChargeStallReasonResolver`

枚举（`app.billing`）：

| 值 | 含义 | 运营该做什么 |
|---|---|---|
| `PAUSED` | 订阅暂停，扣款被冻结 | 需要时恢复订阅，恢复后自动接着扣 |
| `IN_FLIGHT` | 有在途扣款单（`PAYING`），等结果收口 | 等对账，不要重复发起 |
| `NO_PAYMENT_METHOD` | 订阅没有 `ACTIVE` 支付方式 | 先换卡/绑卡 |
| `EXHAUSTED` | 失败次数超过阶梯长度，已停止自动重试 | 换卡后人工重扣，或联系客户 |
| `RETRY_WAIT` | 还在阶梯等待期，任务会自动重试 | 无需动作，等下一档 |

`ChargeStallReasonResolver`（`@Component`）只接收投影里已经查得到的标量
（账单状态、订阅状态、失败次数、在途数、是否有在途支付方式），返回一个原因字符串或 `null`。
阶梯长度从 `yichen.billing.charge.retry-delays-days` 读，与扣款任务同键；
解析函数抽成 `public static parseStages`，`SubscriptionChargeJob` 改为调用它，避免两处各写一份解析。

### 2. 优先级固定，与扣款任务的判定顺序对齐

```
订阅已取消 / 账单非 OPEN → null（不需要归因）
订阅 PAUSED              → PAUSED
存在 PAYING 在途单        → IN_FLIGHT
无 ACTIVE 支付方式        → NO_PAYMENT_METHOD
失败次数 > 阶梯长度        → EXHAUSTED
失败次数 > 0              → RETRY_WAIT
其余                      → null（从未失败，还没轮到）
```

`PAUSED` 排在 `IN_FLIGHT` 之前，是为了与 `SubscriptionChargeJob.attempt` 的短路顺序一致
（ADR 0058 要求暂停判断必须在阶梯判断之前）；暂停前遗留的 `PAYING` 单在恢复后由对账收口，
暂停期间运营唯一该做的事就是决定要不要恢复。

### 3. 扣款尝试的 select 列抽成常量

M47-1 加 `subscriptionStatus` 时漏改了两处详情尝试链，`rs.getString` 直接抛异常把详情接口打成 500。
本轮把这一组列抽成 `CHARGE_ATTEMPT_SELECT` 常量，列表查询与订阅/账单详情的两处尝试链共用：

- `s.status AS subscription_status`
- `i.status AS invoice_status`
- `COUNT(*) FILTER (WHERE po.status = 'FAILED') OVER (PARTITION BY po.invoice_id) AS failed_attempts`
- `COUNT(*) FILTER (WHERE po.status = 'PAYING') OVER (PARTITION BY po.invoice_id) AS in_flight_attempts`
- `EXISTS (SELECT 1 FROM subscription_payment_method pm WHERE pm.subscription_id = i.subscription_id AND pm.status = 'ACTIVE') AS has_payment_method`

窗口函数在 `WHERE` 之后计算，所以列表按 `status=FAILED` 过滤时，`failed_attempts` 仍是该账单的全量失败数，
不会因为只筛失败行而失真。`EXISTS` 走 `uk_payment_method_active` 与 `subscription_id` 索引，单行常数级。

### 4. 前端只翻译，不判断

`ChargeAttemptView` 新增「停滞原因」列，把枚举翻成中文并按严重度着色
（`PAUSED` 警示色、`EXHAUSTED`/`NO_PAYMENT_METHOD` 危险色、其余灰色）。
「重扣」按钮在 `PAUSED` 与 `NO_PAYMENT_METHOD` 上隐藏——这两种情况后端必然 409，隐藏只是少一次白跑，
后端拦截不改。扣款尝试页的筛选条件不动。

## 不做

- **不在扣款任务里复用 resolver 做判定**：任务还要看 `due_at`、在途单、渠道异常分类，把展示口径
  塞进资金路径会让两条规则互相牵制。resolver 是投影，任务仍是权威，口径差异在测试里固定。
- **不按停滞原因筛选扣款尝试**：原因由四列算出来，做筛选就得重写一遍 SQL 条件或建视图，
  而运营真实动作是看列表顶部几条。
- **不输出「下次重试时间」**：它依赖 `lastFailedAt + 阶梯档位`，加字段等于把阶梯算法再抄一遍；
  需要精确时间可以去账单详情看尝试链时间。
- **不在账单列表加订阅与停滞信息**：账单投影与开放 API 共用，扩字段等于扩开放契约（同 ADR 0059）。

## 后果

- 运营在一屏内能分清「等自动重试」和「必须人工介入」，两类事的处理路径完全不同。
- 扣款尝试查询多了两个窗口聚合、一个 `EXISTS` 与一张表 join（`subscription_payment_method`），
  都在单页 ≤ 20 行的量级，可接受；代价是这条查询不再能脱离 `subscription`/`invoice` 单表使用。
- `ChargeStallReasonResolver` 成为阶梯长度的第二个使用方，配置键变更要同时检查任务与投影；
  `parseStages` 共用后解析规则只剩一份。
