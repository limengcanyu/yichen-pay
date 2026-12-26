# ADR 0163：`@Scheduled` 引用的键必须在 application.yml 有定义、默认值一致、文档覆盖

- 状态：已采纳
- 日期：2026-12-26
- 相关：ADR 0143（application.yml 每个键都要有代码读它）、ADR 0144（无默认值占位符必须有定义）、
  ADR 0146（compose 与 application.yml 的默认值一致）

## 背景

ADR 0143 守的是「yml → 代码」：yml 里有的键必须有人读，否则就是死配置。
ADR 0144 守的是「无默认值的占位符必须有定义」——它只看 `${KEY}` 这种写法，
**`${KEY:default}` 一律放行**。于是留下一个反方向的口子：**有默认值的占位符可以完全不在 yml 里出现。**

定时任务正好全踩在这个口子上。项目里 11 个 `@Scheduled` 共引用 20 个键，其中 7 个在
`application.yml` 里根本没有定义，只能靠注解里的默认值活着：

| 键 | 注解默认值 | 所在类 |
|---|---|---|
| `yichen.payment.recover.cron` | `0 20 */2 * * ?` | `PaymentRecoverScheduler` |
| `yichen.payment.zone` | `Asia/Shanghai` | `PaymentRecoverScheduler` |
| `yichen.ledger.integrity.cron` | `0 40 4 * * ?` | `LedgerIntegrityMonitor` |
| `yichen.billing.charge-cron` | `0 5 * * * *` | `SubscriptionBillingScheduler` |
| `yichen.billing.charge-resolve-cron` | `0 */10 * * * *` | `SubscriptionBillingScheduler` |
| `yichen.billing.past-due.cron` | `0 30 4 * * ?` | `SubscriptionBillingScheduler` |
| `yichen.billing.trial-expiry-cron` | `0 15 * * * *` | `SubscriptionBillingScheduler` |

后果不是「跑不起来」，而是**调不动、看不见**：

- **运维在 yml 里找不到这一行。** 想改「扣款任务多久扫一次」，翻遍 `application.yml` 只看到
  `billing.cron`，不知道还有个 `charge-cron`；只能设环境变量 `YICHEN_BILLING_CHARGE_CRON`，
  而这个键名得去读 Java 源码才知道。
- **同一个默认值写在两处。** `${yichen.billing.charge-cron:0 5 * * * *}` 的默认值与
  `application.yml` 里 `${YICHEN_BILLING_CHARGE_CRON:0 5 * * * *}` 的默认值各写一份。
  现在两边一致，但只要有人只改一边：yml 定义了键时注解默认值不生效（看起来没事），
  一旦某个 profile 或部署删掉这一行，注解默认值立刻接管，任务时间悄悄变了。
- **有的任务在运维文档里一个字都没有。** 16 个定时键里 11 个在 `docs/operations.md` 里没出现过，
  `trial-expiry-cron`（每小时第 15 分钟扫试用到期）连文档都没提过——出问题时没人知道有这个任务。

## 决策

新增 `scripts/check_timing_config.py`，四段判定。

### 一、R1 键必须在 yml 有定义

`@Scheduled` 里每个 `${key:default}` 的 `key` 必须能在 `application.yml`（按 YAML 结构展开）里找到。
有默认值不等于不需要定义——**默认值是兜底，不是文档**。

### 二、R2 默认值两处必须一致

注解里的默认值必须等于 yml 里 `${ENV:value}` 的 `value`。这与 ADR 0146（compose 与 yml 默认值一致）
同一口径，只是对象换成注解与 yml。两处不一致时，行为取决于「键最终有没有被定义」，
是最难排查的一类差异。

### 三、R3 形状

- `cron`：6 段（秒 分 时 日 月 周），每段合法；周字段用 `?` 或 `*`/数字，不能与「日」同时都给值。
- `*-ms`：正整数。
- `zone`：形如 `Area/City`。

形状检查挡住的是「cron 少写一个 `*`」这种错——Spring 启动时会抛，但那时已经是部署阶段。

### 四、R4 运维文档必须覆盖

每个定时键都必须在 `docs/operations.md` 出现。同一行内若用反引号写了表达式或毫秒值，
必须与 yml 一致；纯中文描述不参与比对（不猜「每小时第 5 分钟」对应哪个表达式，
这正是 ADR 0159 踩过的假差异来源）。

## 关键取舍

- **正面推翻 ADR 0143 的一个取舍，但只在一个窄范围内。** `check_config_keys.py` 的注释写着
  「反向校验会逼着把所有默认值抄进 yml」，这是当时有意不做的。本期不推翻整句，只把范围收窄到
  `@Scheduled` 的 20 个键：这些不是可选旋钮，而是**运维必须能改的调度参数**，且它们已经在
  `docs/operations.md` 里被当作可查、可调的配置项来写。让「文档写了键名、yml 里却没有这一行」
  继续存在，等于文档指向一个不存在的开关。
- **不解析中文时间描述。** 只在文档里比对「写出来的表达式」。要让运维一眼看懂，
  文档采用固定写法：`` `key`（默认 `0 5 * * * *`，每小时第 5 分钟）``——表达式给机器与精确的人，
  中文给扫读的人，中文写错不影响判定。
- **不把 cron 搬进 `@ConfigurationProperties`。** `LedgerIntegrityProperties` 的注释已经写明这条约定：
  与项目其他定时任务一致，cron 只在 `@Scheduled` 占位符里给默认值。本期不改约定，只要求
  「占位符引用的键在 yml 里有定义」。
- **R1 与 ADR 0143 不冲突也不重复。** 0143 是「yml 有 → 代码要读」，R1 是「代码读 → yml 要有」。
  两条合起来才是双向闭合；此前只有单向。
- **不校验运行时行为。** 脚本静态读注解与 yml，不启动 Spring、不验证 `@Scheduled` 真的按 cron 触发。

## 影响

- `application.yml` 补 7 个键（4 个 billing cron + 1 个 ledger cron + 1 个 payment cron + 1 个 payment zone），
  默认值抄注解里的现值，行为零变化。
- `docs/operations.md` 补一节「定时任务清单」，20 个定时键逐条列出表达式/毫秒值与中文说明。
- 新增一个脚本，十九条变二十条，CI 加在 docs job（它同时读 yml 与文档，和配置类校验同组）。
- 存量默认值全部一致（R2 首跑零差异），修的全是「键没定义」与「文档没写」。

## 已知限制

- **不判「这个任务该不该开」。** 任务是否启用的开关（`yichen.billing.scheduler-enabled`、`*_enabled`）
  归 ADR 0143 的范围，本期不管。
- **不判 `fixedDelay` 与 `fixedRate` 的语义差别。** 两者用同一套「正整数毫秒」形状校验，
  但前者是「上一轮结束到下一轮开始」，后者是「固定频率」，静态无法判断选得对不对。
- **cron 语义合法性只做形状级判断。** 不实例化 Spring 的 `CronExpression`，因此像
  「2 月 30 日」这种永不触发的表达式拦不住。
- **文档只要求「键出现」。** 一行里只有中文、没写表达式的，脚本不会报错——覆盖性靠 R1 之后的人工约束。

## 踩到的坑

**脚本不能用 PyYAML。** 第一版 `import yaml` 读 `application.yml`，本机有 PyYAML、二十个脚本全绿；
推到 CI 后 `docs` job 的第 15 步（本脚本）直接失败，而同一批文件在独立 `docs` workflow 里却是绿的。
原因：`ci.yml` 的 `docs` job 里 `pip install -r requirements-docs.txt` 排在所有校验脚本**之后**，
那时环境里没有 yaml 模块，`import yaml` 立即 ImportError。这也解释了为什么既有 19 个脚本全都手写
缩进栈解析 yml 而不 import 库——不是没想到，是踩过。改法是换成与 `check_config_keys.py` 同一套
缩进栈解析，并在无 PyYAML 的干净 venv 里复验（`python -m venv` + `ModuleNotFoundError: No module
named 'yaml'` 的环境里跑通）。后续新增脚本一律纯 stdlib。
