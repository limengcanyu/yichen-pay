# ADR 0201：Java 读的配置键必须在 yml 里有定义，默认值两侧必须一致

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M153
- 相关：ADR 0143（yml 的键必须有读者）、ADR 0144（无默认值的占位符必须在 yml 有定义）、
  ADR 0163（定时键的三方一致）、ADR 0153（配置类字段与 yml 键成对）、ADR 0165（校验脚本的空真）

## 背景

配置守卫一直只做一个方向。`check_config_keys.py`（ADR 0143）的 docstring 里写着：

> 校验只做一个方向：**yml → 代码**。代码里引用了 yml 没写的键是正常的（几乎每个 `@Value` 都带默认值，
> 并且测试会用 properties 覆盖），反向校验会逼着把所有默认值抄进 yml。

同一个脚本还有一条**窄化反向**（ADR 0144）：只有**没写默认值**的占位符必须在那 yml 里有定义——
因为那种形态缺键会让应用启动就崩（`Could not resolve placeholder`）。`${yichen.x:默认值}` 这种形态
一律豁免：它缺键只是静默取默认值，「本地不配也能起」正是它的用途。

实测这个豁免下积累了什么：

| 事实 | 数字 |
|---|---|
| `application.yml` 里 `yichen.*` 叶子键（补键前 → 补键后） | 71 → 87 |
| Java 里读的 `yichen.*` 键 | 63 |
| **只在注解里有默认值、yml 里根本没有的键** | **16** |

16 个缺键（`grep` 实测）：

```
yichen.billing.charge.batch-size                 100
yichen.billing.charge.lead-seconds               86400
yichen.billing.charge.resolve-after-seconds      600
yichen.billing.charge.resolve-batch-size         20
yichen.billing.charge.resolve-window-seconds     86400
yichen.billing.charge.retry-delays-days          1,3,5,7
yichen.billing.past-due.batch-size               50
yichen.billing.past-due.grace-days               7
yichen.billing.past-due.max-batches              20
yichen.billing.trial-grace-days                  14
yichen.console.overview.manual-action-window-hours 24
yichen.payment.recover.after-hours               24
yichen.payment.recover.batch-size                20
yichen.payment.recover.enabled                   false
yichen.payment.recover.window-days               7
yichen.settlement.require-clean-reconciliation   true
```

这些东西**不是内部细节**——其中 6 个已经被文档当成可配置项写出来了：

| 键 | 文档在哪怎么写 |
|---|---|
| `yichen.billing.charge.retry-delays-days` | `docs/api.md`：扣款失败的重试阶梯，默认 `1,3,5,7` |
| `yichen.billing.past-due.grace-days` | `docs/api.md` / `docs/state-machine.md`：逾期订阅宽限期 |
| `yichen.billing.trial-grace-days` | `docs/operations.md` / `docs/state-machine.md`：试用到期宽限 |
| `yichen.payment.recover.enabled` | `docs/operations.md`：悬置支付单回查的开关 |
| `yichen.settlement.require-clean-reconciliation` | `docs/operations.md`：结算出账前的对账差异闸门 |
| `yichen.console.overview.manual-action-window-hours` | `docs/api.md` / `docs/operations.md`：运营总览的人工介入窗口 |

文档承诺「这个可以调」，配置载体里却没有那一行。运维照着文档改 yml 时会发生什么：

1. 找不到锚点，只能凭记忆新增一段 —— 层级极易写错（把 `billing.charge.retry-delays-days` 写成
   `billing.charge-retry-delays-days`）；
2. Spring 的 relaxed binding 对**未知键不报错**：写错的键安静地躺在 yml 里，任务仍按注解默认值跑；
3. 重启、看日志、看指标，一切正常 —— **「改了配置没生效」没有任何可见信号**。

还有一层更隐蔽的：这 16 个键的默认值**只存在于注解里**。ADR 0163 已经为 19 个定时键建立了
「注解默认值 = yml 默认值 = 文档取值」的三方核对，而非定时键一次也没核对过。今天没有不一致是运气，
不是守卫。

## 决策

### 1. yml 补齐这 16 个键

值一律等于注解里的默认值，按语义归段（`billing.charge` / `billing.past-due` / `payment.recover` /
`settlement` / `console.overview`），环境变量名沿用现有缩写习惯（`YICHEN_BILLING_CHARGE_*`、
`YICHEN_PAYMENT_RECOVER_*`、`YICHEN_SETTLEMENT_*`）。

补键本身不改变任何运行时行为（yml 值 == 原注解默认值），它改变的是**可发现性**：运维能在 yml 里
找到那一行、改它、并在重启后看到效果。

### 2. 守卫扩成「代码 ↔ yml ↔ 文档」三方一致：`check_config_defaults.py`（第 44 个脚本）

| 段 | 判什么 | 反例 |
|---|---|---|
| R1 定义 | Java 里每个 `${yichen.*}` 键必须在 `application*.yml` 有叶子键 | 新加的 `@Value("${yichen.x.y:1}")` 忘了进 yml |
| R2 默认值一致 | yml 值若是 `${ENV:v}` 则 `v` 必须等于注解默认值；yml 是纯字面量则直接相等 | yml 写 `grace-days: ${...:14}` 而注解写 `:7` |
| R3 文档覆盖 | `docs/operations.md` 的「配置参考」表必须覆盖每个 `yichen.*` 键 | 新增键不写文档，运维不知道它存在 |
| R4 文档取值 | 表里写的默认值必须等于 yml 的默认值 | 改了 yml 忘记改文档表（读者按文档配出另一个值） |
| R5 表无死键 | 表里不得出现 yml 已不存在的键 | 删了配置项，文档还在教人配它 |
| R6 自证计数 | yml 的 yichen 键 ≥ 85、注解键 ≥ 60、文档表行 ≥ 85 | 解析器退化后静默全绿（ADR 0165） |

R2 的比较要认三种 yml 写法：`${ENV:v}`（取 `v`）、`${ENV:${ENV2:v}}`（取最内层 `v`）、纯字面量
（`include: health,info` 这种不走本段）。`${yichen.stripe.secret-key:}` 的空默认值与文档表里的「（空）」
对应。

### 3. `docs/operations.md` 补一张完整的「配置参考」表

按 yml 的分段顺序列出每个键、默认值、说明。这张表是 ADR 0163「定时任务清单」的超集——那张表只列
19 个定时键，这张列全部。

## 取舍

- **不禁止带默认值的占位符。** ADR 0144 已经论证过空默认值（`${yichen.x}`）会让应用启动就崩；
  要求每个键都必须显式配置才能启动，等于把「本地起得来」这件事交给运气。
- **不做「键 → 环境变量名」的机械校验。** 现有命名有缩写（`yichen.reconciliation.zone` 绑
  `YICHEN_RECON_ZONE`），强行定规则会逼着改名，而改名会让已经按旧名配置的部署静默失效。
- **不重复 `@ConfigurationProperties` 前缀类。** 那类键由 ADR 0153 的守卫双向核对，本期只管
  `${yichen.*}` 占位符形态。

## 反向验证

九段逐条 mutate 后跑 `check_config_defaults.py`，必须按段红、基线绿、恢复后绿（实测 9/9 MISMATCH=0）：

| 段 | mutate | 脚本回声 |
|---|---|---|
| R1a | 删掉 yml 的 `billing.charge.batch-size` | `[FAIL] R1 yichen.billing.charge.batch-size 只在注解里有默认值 ['100']，application.yml 没有这个键` |
| R1b | 删掉 yml 的 `billing.trial-grace-days`（文档写过、配置里原本没有的那个键） | `[FAIL] R1 yichen.billing.trial-grace-days 只在注解里有默认值 ['14']` |
| R2a | yml 的 `past-due.grace-days` 默认值改成 14 | `[FAIL] R2 yichen.billing.past-due.grace-days 的默认值两侧不一致：注解 '7' / yml '14'` |
| R2b | 注解的 `trial-grace-days` 默认值改成 30（yml 仍 14） | `[FAIL] R2 yichen.billing.trial-grace-days 的默认值两侧不一致：注解 '30' / yml '14'` |
| R2c | 同一个键在两处注解写 14 和 30 | `[FAIL] R2 … 在注解里写了多个不同默认值 ['14', '30']：代码内部就不是一个口径` |
| R3 | 配置参考表漏掉结算闸门那一行 | `[FAIL] R3 yichen.settlement.require-clean-reconciliation 没有进 docs/operations.md 的「配置参考」表` |
| R4 | 表里把 `resolve-after-seconds` 写成 900 | `[FAIL] R4 配置参考表里 … 写的是 '900'，yml 的默认值是 '600'` |
| R5 | 表里塞一个 yml 不存在的死键 | `[FAIL] R5 配置参考表里的 yichen.settlement.removed-key 在 application.yml 里已经不存在了` |
| R6 | 脚本里 `MIN_YML_KEYS` 抬到 500 | `[FAIL] R6 yml 只解析到 87 个 yichen 叶子键（下限 500）：解析器退化了` |

R1a 就是这期要收掉的原状：键只在注解里有默认值、yml 里根本没有那一行，而**四个既有配置守卫当时全绿**
（它们查的是反方向）。R2c 是补充发现：这类键往往在多个类里各写一遍默认值，两处一旦分叉，
「默认值」本身就没有单一来源了。

## 已知限制

- 只覆盖 `${yichen.*}` 形态；`spring.*` / `management.*` / `server.*` 不在本期（它们的读取方是框架，
  没有「Java 侧默认值」可比）。
- 文档表保证「键存在 + 默认值一致」，不保证说明文字的准确性——文字仍靠人读。
- R1 只能看到静态占位符；运行期拼接出来的键名（目前没有）不在判据里。
