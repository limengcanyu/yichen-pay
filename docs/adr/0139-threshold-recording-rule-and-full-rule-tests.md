# ADR 0139：阈值也是记录规则，告警规则测试做到全覆盖

## 状态

已采纳（M91）

## 背景

ADR 0138 把窗口与聚合收敛进 `yichen:lock_timeouts:10m`，但诚实留下两条尾巴：

1. 阈值 20 仍写两处——`alerts.yml` 的告警判定、面板 JSON 的 `vector(20)` 参考线。当时的论证是
   「编码成 0/1 越线指标能让数值只剩一处，但表达式从 `> 20` 变成 `== 1`，读规则的人再也看不出超过多少」。
   这个论证只对了一半：还有一种做法既保住可读性、又让数值只剩一处——**阈值本身也是一条序列**。
2. 规则测试只有一个样例。ADR 0138 只测了 `YichenLockTimeouts`，剩下 13 条依旧只过语法检查。
   这类错误是均匀分布的：谁写错都可能写错，测一条拦不住另外十三条。

## 决策

### 1. 阈值改成记录规则，告警用 `scalar()` 取它

```promql
# 记录规则
- record: yichen:lock_timeouts:threshold
  expr: vector(20)

# 告警
expr: yichen:lock_timeouts:10m > scalar(yichen:lock_timeouts:threshold)
```

面板 B 查询从 `vector(20)` 改成 `yichen:lock_timeouts:threshold`。

**为什么必须套 `scalar()`——这是本轮测试跑出来的第一个坑，而且是最危险的那个。** 左边
`yichen:lock_timeouts:10m` 带 `zone` 标签，右边 `yichen:lock_timeouts:threshold` 无标签。三种写法：

| 写法 | 结果 | 后果 |
|---|---|---|
| `A > B`（直接比较） | 默认按标签全等匹配，`{zone}` 与 `{}` 不匹配 | **结果永远为空，告警永远不响**。语法合法、`promtool check rules` 通过，线上只是「安静」 |
| `A > on() B` | 能匹配，但 Prometheus 在 `on()` 下把结果标签裁剪成 on 列表 | 告警触发，但 **`zone` 标签消失**，处置时无法按 zone 定位（描述里那句「先看 zone 标签」变成空话） |
| `A > ignoring(zone) B` | 匹配正确，但多个 zone 撞同一条阈值 | `multiple matches for labels: many-to-one matching must be explicit`，规则加载即报错 |
| `A > scalar(B)` | 阈值本来就该是标量 | 标签完整保留、无匹配歧义 ✓ |

第一个写法尤其值得记：它不报错、不告警、什么都不发生。如果只在本地看一眼 `promtool check rules`，
这条规则会以「永远安静」的形态上线——而「告警永远不响」比「告警误报」更难发现。

`scalar()` 的代价：如果 `yichen:lock_timeouts:threshold` 因为某种原因变成零个或多于一个样本，
`scalar()` 返回 NaN，比较为假，告警静默失效。它有记录规则 `vector(20)` 兜底，且删掉那条记录规则会让
测试立刻红，风险可接受。

**剩下的一处是颜色，不是判定**：面板 `fieldConfig.defaults.thresholds` 里仍要写 20 给曲线上色，
因为 Grafana 的阈值线不能引用查询结果。它即使写错，影响的也只是「线画红了还是绿了」——告警是否触发
完全不看它。ADR 0137 那条「改一处忘另一处就会重现面板超、告警不响」的风险由此消失。

### 2. `alerts_test.yml` 覆盖全部 13 条短 for 规则，长 for 规则单独一个文件

每条规则至少两个断言：条件未满足时不触发（`exp_alerts: []`）、满足且经过 `for` 之后触发（标签齐全）。

按规则形态分四组，每组测它最容易错的那个点：

| 组 | 规则 | 测什么 |
|---|---|---|
| 抓取与积压 | `YichenAppDown`、`YichenOutboxDeadBacklog`、`YichenWebhookBacklogAlerting` | `for` 的持续时间：早期空、经过 `for` 才 firing |
| `enabled` 前置 | `YichenOutboxPendingStuck`、`YichenPaymentRecoverParked`、`YichenChargeUnknownParked`、`YichenLedgerIntegrityFindings` | **开关关掉时指标再难看也不响**（这几条指标关任务后会停在旧值，误报一次就没人信了） |
| 时间阈值 | `YichenRefundProcessingStuck`、`YichenReconciliationTicketsOpen` | 秒数阈值：299 / 86400 不响，301 / 90000 且过 `for` 才响 |
| `increase` 类 | `YichenChannelErrors`、`YichenRateLimitRejected`、`YichenMerchantQuotaRejected`、`YichenLockTimeouts` | 窗口与阈值两个方向：低速不响、高速响；`YichenChannelErrors` 与 `YichenLockTimeouts` 同时验证标签 |

`YichenLedgerIntegrityBlind`（`for: 26h`）放进 `alerts_test_long_for.yml`，那份文件的
`evaluation_interval: 1h`。

**第二个坑：test case 级的 `interval` 不改变采样间隔。** 实测写 `interval: 1h` 后，序列仍按文件级
`evaluation_interval`（1m）采样，`eval_time: 2h` 时样本早已过期，规则看起来「永不触发」——会得出
错误的结论。所以长 `for` 规则只能靠**文件级** `evaluation_interval` 提速（26h 从 1560 轮降到 27 轮）。
两个文件在 CI 里都跑。

### 3. 不测的东西

- **阈值是否合理**：测试证明「20 会响、19 不响」这类逻辑，证明不了 20 该不该。那是运营判断。
- **指标是否真的存在**：`/actuator/prometheus` 是否暴露 `yichen_lock_timeouts_total`、标签是否真叫 `zone`，
  由集成测试与线上抓取证明。规则测试喂的是合成序列。
- **规则是否都被测过**：`promtool test rules` 不检查覆盖率。新加规则不写测试不会报错，靠 review 与本文档。

## 已知限制

1. **面板上色的 20 仍是第二处**（Grafana 阈值不能引用查询结果）。它只决定颜色，不决定是否告警；
   写错的表现是「告警响了、线还是绿的」——一眼能看出的不一致，而不是相反的错觉。
2. **`scalar()` 让阈值缺失时静默失效**（NaN 比较为假）。靠记录规则 `vector(20)` 与测试双重保证。
3. **规则测试与文案强耦合**：14 条规则的 summary/description 都钉在测试里，改一句文案就要同步改。
   有意为之——改文案时被提醒一句，好过文案悄悄漂移；文案是告警唯一的解释来源。
4. **两个测试文件**：短 for 与长 for 分开，因为 `evaluation_interval` 是文件级的。多一个文件，
   CI 多一个参数，换来长 for 规则可测。
5. **`alerts_test.yml` 是长文件**（13 条 × 两段断言）。用分组注释维持可读性，不为缩短而抽片段（YAML 不支持）。

## 验证

- `promtool check rules` → 16 runs（14 条告警 + 2 条记录规则）
- `promtool test rules` 两个文件 → 13 + 1 个 test case 全绿
- **三种写法实测结果**（决定用 `scalar()` 的直接依据）：
  - `A > B` → 结果 `nil`，告警永不触发
  - `A > on() B` → 触发，但告警标签只剩 `severity`，`zone` 消失
  - `A > ignoring(zone) B` → 规则加载报 `many-to-one matching must be explicit`
  - `A > scalar(B)` → 触发，标签 `{severity="warning", zone="console"}` 完整
- **反向验证三处，都能被拦住**：
  - `YichenChannelErrors` 窗口 `[10m]` → `[1h]`：低速那条也越线，期望只有 `provider="fake"` 却拿到两条，红
  - 删掉 `YichenOutboxPendingStuck` 的 `and on() yichen_webhook_enabled == 1`：开关关掉的断言（15m 应为空）红
  - 阈值记录规则 `vector(20)` → `vector(30)`：锁超时 20 分钟的断言（应 firing）红
- 起一次性 Prometheus 真加载：`/api/v1/rules` 返回 2 groups / 16 rules，
  阈值记录规则在列表里，告警表达式引用它
