# ADR 0115：把三类悬置并进运营总览

## 状态

已采纳（M73）

## 背景

到 M72 为止，「钱可能已收在渠道、本地账上没有」的单据已经有三条独立跑道，各自有自动机制、
各自有 Gauge、各自有控制台入口：

| 跑道 | 判定条件 | 自动机制 | 控制台入口 |
|---|---|---|---|
| 普通支付悬置 | `status='PAYING'`、无账单关联、渠道已受理、安静超 `recover.after-hours` | `PaymentRecoverJob` 每小时重放 + 只读回查 | 支付列表「仅看悬置」（ADR 0113） |
| 扣款未知悬置 | 有关联账单、`status='PAYING'`、安静超 `charge.resolve-window-seconds` | `ChargeUnknownResolveJob` 窗口内重放、窗口外只回查 | 扣款尝试页（按 `PAYING` 近似） |
| 退款卡单 | `status='PROCESSING'` | `RefundRecoveryJob` 定期重放 | 退款列表（按 `PROCESSING` 近似） |

问题是**入口分散**：运营要先知道「去哪一页看」，才可能看见。而现实里每天唯一会被打开的页面
是运营总览。三条跑道都不在总览上，等于把最需要盯的数字放在了最少被看见的地方。

## 决策

### 1. 加第七个区块 `parked`，三个数分列而不合并

总览原有的六个区块（今日支付、今日退款、对账积压、账本巡检、Webhook 积压、扣款停滞）都是
「一段时间内的量」或「某个队列的积压」。悬置是**第三种语义**：自动机制已经交不动的存量。
混进任何已有区块都会让那个区块的数字突然有两种含义，所以单开一个区块，内含三个计数：

- `payments`：普通支付悬置中**已超窗口**的部分
- `charges`：扣款未知悬置中**已超窗口**的部分
- `refunds`：发起超过 `refund.processing-timeout-seconds` 仍未到终态的退款单

三个数不合并成一个总数：它们的处置动作完全不同（前两类去渠道后台核对，第三类查渠道退款状态），
一个总数只会引出「那我现在该干什么」的追问——这是 ADR 0113 把 `withinWindow` / `parked`
拆开的同一条理由。

### 2. 只数「自动机制已经放弃」的那部分

窗口内的悬置**不进总览**。理由：窗口内还有任务在按节奏重放，运营此刻插手的价值是负的
（可能和任务撞在同一个幂等键上），而且数字会在几小时内自然归零。总览要回答的是
「有哪些已经开始需要人」。

三处阈值都直接取既有配置，不新增：

- 支付：`yichen.payment.recover.after-hours` + `yichen.payment.recover.window-days`
- 扣款：`yichen.billing.charge.resolve-window-seconds`
- 退款：`yichen.refund.processing-timeout-seconds`

### 3. 支付与扣款复用同一份判定 SQL，退款用「等待时长」

支付侧直接复用 `ConsoleQueryRepository.appendStalled`（与 `PaymentRecoverJob` 候选查询、支付列表
`stalled=true` 三处逐字一致），保证「总览说有 2 张」与「点进去看到 2 张」不会打脸。

扣款侧的条件与 `PaymentOrderRepository.countUnknownChargesBefore` /`findParkedUnknownCharges`
一致，但**不调用端口方法**：那两个方法没有商户维度，给它们加切片参数会把 job 的调用面一起污染。
在 `ConsoleQueryRepository` 里写一条同条件的计数 SQL，并在注释里指回端口方法。

退款侧不用 `yichen.refund.processing` 指标（那是全量 `PROCESSING`，含刚发出去的），
改为按 `created_at <= now - processing-timeout` 数——这是**运营视角的等待时长**，不是
「没人管」的判定：补偿任务其实一直在重试，超时只说明这张单已经等了一段时间还没收敛。

### 4. 阈值在控制器算，仓储只收 `Instant`

`ConsoleOverviewController` 注入三个配置并算出三个截止时间，通过
`ConsoleQueryRepository.ParkedWindows` 一次传入。仓储不做配置读取，SQL 里也不出现
`now()`——所有时间点由调用方给定，测试才能把时钟钉死。

### 5. 前端一张卡片，三个数字各自下钻

卡片标题「悬置未收口」，主数字是三个数之和；下方一行给三处明细，各自是链接：

- 支付 → `payments?stalled=1`（M71-2 已有）
- 扣款 → `charge-attempts?status=PAYING`（该页已支持 `?status=`）
- 退款 → `refunds?status=PROCESSING`（本轮为该页补上 `?status=` 初值，范式同 `ChargeAttemptView`）

任一大于 0 时主数字用警告色。不做总计为零时的特殊文案——零就是零，「0 张」本身是好消息。

### 6. 不加新的列表页或筛选端点

三类悬置各自都已经有落脚的页面，本轮只补一个 `?status=` 的初值读取。新开「悬置中心」页会
让第四处入口出现，与「合并入口」的初衷相反。

## 后果

- `ConsoleViews` 加 `OverviewParkedStats`，`ConsoleOverviewView` 加 `parked` 字段（契约新增必填字段）。
- `ConsoleQueryRepository.overview` 签名多一个 `ParkedWindows`，内部多三条计数 SQL。
- `ConsoleOverviewController` 多注入三个配置项。
- 前端总览多一张卡片，退款列表补 `?status=` 初值。
- 无迁移、无新表、无新指标。

## 已知限制

- 扣款未知悬置的控制台下钻是「近似」的：`charge-attempts?status=PAYING` 会把窗口内、还在重放的
  尝试一起列出来，与总览的数字不等。这是刻意的——该页是「尝试流水」视角，不该为总览再劈一条筛选。
- 退款卡单用 `created_at` 而非「补偿任务已重试几次」，因为后者没有落库。若将来需要区分
  「重试中」与「重试无效」，需要给退款单加重试计数列。
- 三个数都是全局/商户切片计数，不区分渠道；渠道维度的分布看渠道流水页。
- 总览仍不显示最老等待时长（只有数量）。数量为零时最老等待无意义，数量非零时点进去能看到时间。

## 验证

- `ConsoleOverviewIntegrationTest` 新增用例：造一张超窗口的普通悬置单、一张超窗口的扣款未知单、
  一张超时未完成的退款单，断言 `parked` 三个数各为 1，且窗口内的单不计入。
- 商户切片用例扩展：`parked` 在商户用户视角下只算本商户。
- 前端 `OverviewView.spec.ts`：三个数字渲染、>0 时警告色、三处下钻 URL。
- `RefundListView.spec.ts`：`?status=PROCESSING` 初值生效。
