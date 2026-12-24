# ADR 0138：锁超时口径收敛到记录规则，并让告警规则可被测试

## 状态

已采纳（M90）

## 背景

ADR 0137 自己留下一条限制：阈值 20 与窗口 10m 在 `alerts.yml` 与面板 JSON 各写一遍，改一处忘另一处就会
重现「面板没超、告警却在响」。这条限制不是洁癖——面板与告警回答的是同一个问题，口径一分叉，人就会去
怀疑规则而不是去看系统。

还有一层更根本的问题：**规则文件从来没有被测试过**。`promtool check rules` 只校验语法：窗口写成 `[5m]`、
标签写错、阈值多加一个 0、`for` 从 `5m` 变成 `0m`，全都「校验通过」。从 M29 起的十几条规则，一直靠人读。

## 决策

### 1. 新增记录规则 `yichen:lock_timeouts:10m`

```promql
sum by (zone) (increase(yichen_lock_timeouts_total[10m]))
```

放在 `deploy/observability/alerts.yml` 里新增的独立 group `yichen-pay-recording`。告警改判
`yichen:lock_timeouts:10m > 20`，面板 A 查询改画 `yichen:lock_timeouts:10m`。

**窗口与聚合从此只有一处。** 这是这次收敛真正消除的风险：窗口是最容易被凭印象写错的部分（`[5m]` 与
`[10m]` 在告警里差一倍，在面板上看起来只是曲线矮一半），而聚合维度写错会让三条线变一条。

**阈值仍出现在两处**（告警判定 20、面板参考线 20），但性质变了：面板那条线降级为**视觉参考**，
不参与任何判定。面板的 `description` 与 `docs/operations.md` 都写明「判定唯一来源是 `alerts.yml`」。
把阈值也编码进记录规则（算成 0/1 的越线指标）能让数值只剩一处，代价是告警表达式从 `> 20` 变成
`== 1`——读规则的人再也看不出「超过多少」，为了消灭一处重复牺牲可读性，不划算。

### 2. 为什么记录规则也放 `alerts.yml`

`deploy/observability/prometheus.yml` 的 `rule_files` 只挂了一个路径。新开一个文件就要多一个挂载与
一处可能写错的路径，而记录规则与用它的告警放在一起，改阈值时不会漏看。代价是文件名与内容有偏差
（`alerts.yml` 里现在也有 recording rule），改名会牵动 compose、文档、CI 三处，收益不足。

### 3. 新增 `alerts_test.yml`，用 `promtool test rules` 覆盖语义

```yaml
rule_files: [alerts.yml]
evaluation_interval: 1m
tests: ...
```

覆盖两类断言：

| 用例 | 断言 |
|---|---|
| 每分钟 +1、持续 30 分钟 | `yichen:lock_timeouts:10m{zone="console"}` 在 10 分钟处为 10；`YichenLockTimeouts` 全程不触发 |
| 每分钟 +3、持续 30 分钟 | 记录规则按 zone 给到 30；告警在 `for: 5m` 满足后 firing，标签带 `zone` |

**不测 20 / 21 的边界值**：`increase()` 会对窗口首尾做外推，边界结果取决于样本相位而不是规则逻辑，
测出来的是相位。边界由人读规则确认，测试负责「方向对、`for` 生效、标签没丢」。

代价要说清：`promtool test rules` 的 `alert_rule_test` 要求 `exp_annotations` 与规则文案**逐字相等**，
以后改 summary / description 必须同步改测试。这是有意的——告警文案是给人看的最后一道，让它也受约束
比让它悄悄漂移好。

### 4. CI 加一步 promtool

`.github/workflows/ci.yml` 的 `docs` job 加「规则语法 + 规则语义」两步，镜像固定成与本地、compose 一致的
`prom/prometheus:v3.17.0`：本地绿、CI 红的版本差异，在配置校验上尤其难查。

## 已知限制

1. **阈值仍在两处**（告警 20、面板参考线 20），只是面板那条不再参与判定。见决策 1 的取舍。
2. **文件名 `alerts.yml` 现在也装记录规则**，名字比内容窄。
3. **`promtool test rules` 测不到真实抓取**：`/actuator/prometheus` 是否真的暴露 `yichen_lock_timeouts_total`、
   标签名是否真叫 `zone`，这些只有集成测试与线上能证明。规则测试与指标测试各管一段。
4. **记录规则重启后要等一个窗口才有值**：新序列没有历史样本，`increase` 在头 10 分钟偏小甚至为空。
   面板初期空白不是故障，告警也不会因此误报（值偏小只会更不容易越线）。

## 验证

- `promtool check rules` → 15 runs（14 条告警 + 1 条记录规则）
- `promtool test rules` → 两个用例全绿
- **反向验证**：把记录规则的窗口从 `10m` 改成 `5m` → 第一条用例的期望值失败；把阈值从 20 改成 30 →
  第二条用例不再 firing。两处都能被测试拦住，说明测试确实读到了规则本体
- 起一次性 Prometheus 加载同一份规则文件，`/rules` 接口能看到记录规则与告警都装载成功
