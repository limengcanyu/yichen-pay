# ADR 0114：悬置量的告警闭环

## 状态

已采纳（M72）

## 背景

两条悬置跑道各自产出了 Gauge，但 `deploy/observability/alerts.yml` 里一条规则都没有：

- `yichen_payments_recover_parked`：普通支付单超回查窗口仍停在 `PAYING`（ADR 0112）
- `yichen_billing_charge_unknown_parked`：订阅扣款单超重放窗口仍停在 `PAYING`（ADR 0035 / 0036）

两个数的含义都是「自动机制已经放弃这批单，钱可能在渠道侧、本地账上没有」。指标存在而无人盯，
等于只能靠人偶尔点进控制台看——出事的正是不会有人主动去看的时刻。

## 决策

### 1. 两个 parked 都告警，阈值取 `> 0`

不设「超过 N 张才告警」。超窗口本身已经是自动机制的终点，哪怕只有 1 张，也说明有一笔钱
可能收在渠道、账上没记。给一个容忍数量反而会制造「少量可以不管」的错觉，而这个错觉的代价
是账实不符长期积压。

### 2. 告警必须带 `enabled` 条件，为此补两个 `enabled` Gauge

这是本轮的主要技术判断。两个 parked Gauge 注册在 job bean 里，job 是常驻 bean，只有调度器
带 `@ConditionalOnProperty`：

- 关掉开关只停调度，**Gauge 停在上一轮的值**；
- 于是「先开了任务、出现过 2 张悬置、后来关掉任务」会让 `parked=2` 永久保留，
  告警从此常亮，而实际上根本没人再回查。

所以规则写成 `... > 0 and on() yichen_payments_recover_enabled == 1`，并在 job 里补
`yichen.payments.recover.enabled` / `yichen.billing.charge.unknown.enabled` 两个 Gauge。
这与 M29 的 `yichen_webhook_enabled`、M61 的 `yichen_ledger_integrity_enabled` 是同一范式：
**一个只在开关打开时有意义的告警，必须同时知道开关状态**。

扣款侧读的是 `yichen.billing.scheduler-enabled`——收口任务挂在 `SubscriptionBillingScheduler` 上，
就该按它真实的开关报，不另造一个配置项。

### 3. `for: 30m`

两个任务都是低频率（支付回查每 2 小时、扣款收口每 10 分钟），瞬时抖动少；30 分钟足够跨过
一轮扫描，避免「刚部署、Gauge 还没写入」这种冷启动误报。

### 4. severity 取 `warning`，不取 `critical`

`critical` 留给「正在发生的资金错误」（账本巡检差异、退款长卡）。悬置是「尾部长尾」：
用户放弃支付、渠道意图过期都会自然落在这里，多数需要核对而不需要叫醒人。但描述里把
「钱可能已在渠道侧」写明，避免被当成纯噪音。

### 5. 不新增「任务未启用」告警

两个开关默认都是关闭的。加一条 `absent()` / `enabled == 0` 的告警会让每个新环境、每次本地
起服务都响一次，久了就变成人人静音的背景音——比没有告警更坏。改为在运维文档里说明：
**开关关闭时悬置量不可观测**，属已知限制，生产应显式打开。

### 6. 不动 Grafana 面板

总览面板是「业务量」视角，悬置是异常视角，两块指标混在一张图上会稀释各自的可读性。
控制台的「仅看悬置」（ADR 0113）已经是更好用的下钻入口，面板留待有明确的运营值班需求时再谈。

## 后果

- 两个 job 的构造各加一个 `@Value` 布尔参数，各注册一个 `enabled` Gauge；无迁移、无新表。
- `alerts.yml` 加两条规则，都带 `enabled` 前置，任务关闭时自动沉默。
- 运维文档补两条告警的处置路径（去哪里看那几单、点哪个按钮）。

## 已知限制

- 开关关闭期间 `parked` 既不更新也不告警，悬置量完全不可见——这是刻意的取舍，不是遗漏。
- 告警粒度是全局（不分商户）。分商户告警要先有商户维度的 Gauge，而当前两个 Gauge 是全库计数；
  在悬置量通常个位数的阶段，加维度只会让规则更难读。
- `promtool` 校验只在本地用容器跑过，CI 没有为此加任务（`docs.yml` 只跑 mkdocs）。

## 验证

- `PaymentRecoverJobIntegrationTest`：开关打开时 `yichen_payments_recover_enabled` 为 1；
  关闭时为 0（同 `ChargeUnknownResolveJobIntegrationTest` 的扣款侧断言）。
- `promtool check rules deploy/observability/alerts.yml` 通过（用 `prom/prometheus` 容器执行）。
