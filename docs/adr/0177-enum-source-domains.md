# ADR 0177：契约枚举溯源到状态域，白名单不得是伪装的自定义

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M129
- 相关：ADR 0168（契约枚举溯源到取值域）、ADR 0176（字面量状态域的取值必须显式声明）、
  ADR 0155（状态取值与前端标签双向一致）、ADR 0167（前端字面量联合与契约 enum 一致）、
  ADR 0175（枚举列的值域从 status 扩到全部带 CHECK 的列）

## 背景

ADR 0168 让每个非状态 enum 字段必须用 `x-enum-source` 声明取值从哪来：

- `enum:Xxx` —— 后端 Java 枚举；
- `sql:表.列` —— 某条统计 SQL 的固定取值；
- `contract` —— 契约自己定义，必须在 `check_enum_sources.py` 的 `REASONS` 里逐条写明
  「为什么后端没有单一类型承载 + 谁在守」。

M128 落地后 `REASONS` 有 12 条。逐条复核发现，其中 10 条并不是「后端没有单一来源」，
而是**来源存在、只是当时没有用脚本认识的形式表达**：

| 字段 | 真实来源 | 当时写成 contract 的理由 |
|---|---|---|
| `ReconTicketAgingBucket.bucket` | M128 的 `AgingBucket` 域 | 「由对账 SQL 的 CASE 生成，没有 Java 类型」 |
| `ConsoleUser.role` / `ConsoleUserRow.role` | `app_user.role` 建表 CHECK | 「角色名散在 `hasRole("PLATFORM_ADMIN")` 字符串里」 |
| `ManualReview*` 三个 `targetType` | `manual_review.target_type` 建表 CHECK | 「没有 Java 类型承载」 |
| `ManualReview*` 三个 `conclusion` | `manual_review.conclusion` 建表 CHECK | 「Java 侧直接透传字符串」 |
| `WebhookDelivery.aggregateType` | `outbox_event.aggregate_type`（无 CHECK） | 「只有支付与退款两种」 |

这不是命名问题，是一处**静默失效**：`contract` 的含义是「这里没人守，只靠一句话说明」。
一旦某个域和它对应的契约值各自漂移——比如 `manual_review.conclusion` 的 CHECK 新增一个
`CHANNEL_REVERSED`，或前端角色表加了第三种角色——契约、前端标签、后端 CHECK 三处不再有
任何脚本比对，构建仍然全绿，而使用方按契约枚举写的分支会把这个新值当成未知值处理。

同时 `REASONS` 只做了「有条目就不报」的单向检查：谁都可以给任意字段补一条看起来合理的理由，
把违规洗成合规，而没有任何东西检查「这个理由是不是真的」。

## 决策

### 一、新增第五种溯源类型 `domain:<域名>`

`x-enum-source` 增加 `domain:Name`，`Name` 取自 `check_status_labels.DOMAINS` 的 23 个状态域
（12 个 enum、6 个 check、5 个 explicit）。脚本按名取域，要求契约取值集合与域**集合相等**，
方向分别报错：

- 契约缺某值：`契约缺 MERCHANT_USER（后端会产出，使用方会当未知值）`；
- 契约多某值：`契约多 XXX（取值域里没有这个值）`。

`domain:` 与 `enum:` 的分工是「域从哪里来」而不是「域在哪定义」：`enum:` 直接指向一个 Java 枚举，
`domain:` 指向状态域表里那一格，取值可能来自枚举、建表 CHECK 或显式清单。两条路径都进状态域，
所以新增 `MIN_DOMAIN_SOURCED = 8` 的防空真下限（当前 10 处）。

### 二、`contract` 白名单只能用给「取值不属于任何已知域」的字段（R5）

R5 判定：某字段标了 `contract`，而它的取值集合恰好等于某个状态域 → 直接报错，并给出应写的
`domain:Xxx`。这样上表 10 条伪装理由全部被清掉，`REASONS` 从 12 条降到 3 条：

- `SettlementMonthStatementDriftField.field`：体检 SQL 的列别名集合，不是业务枚举；
- `PlanChangeQuote.effective`：后端以 `EFFECTIVE_` 前缀常量表达，名称与契约不同形；
- `InvoiceDetail.kind`：详情页把「账单类型 + 状态」两个域合并成一个展示口径。

R5 是单向强约束的补口——它不检查理由写得好不好（那无法自动判定），但它保证**理由不能是
「这个域其实存在，但我懒得接上」**。`MIN_CONTRACT` 从 4 降到 3，防止有人用「删条目 + 改 domain」
的顺手操作把白名单清空后无人察觉。

### 三、同一组取值可以对应两个域，但必须两个域

`outbox_event.aggregate_type` 与 `manual_review.target_type` 的取值都是 `{PAYMENT, REFUND}`，
语义不同（出站事件的聚合对象 vs 人工结案的对象）。R5 只按集合相等判定，会把
`WebhookDelivery.aggregateType` 硬指到 `ManualReviewTargetType` 上——那才是真正的错误绑定，
ADR 0175 已经踩过「列名不是键、同名不同域」的坑。

处理方式不是给 R5 加例外清单（例外清单会立刻变成第二个白名单），而是**新建自己的域**：

```python
{"name": "OutboxAggregateType", "rule": "explicit", "values": ["PAYMENT", "REFUND"],
 "source": ".../PaymentApplicationServiceImpl.java", "coverage": "advisory"}
```

域按名字被引用，两个域取值相同不冲突。`outbox_event.aggregate_type` 没有建表 CHECK，
所以这个域只能是 explicit，并由 source 做存在性反证（两个字面量在
`PaymentApplicationServiceImpl` 的 861/882 行确实被写入）。

### 四、连带补两个缺失的域

`UserRole` 与 `ManualReviewTargetType` 之前根本没有进 `DOMAINS`，所以前端标签校验也覆盖不到它们。
加 `UserRole` 后 `check_status_labels` 立刻报出 `UserListView.vue` 的问题：模板里两处
`row.role === 'PLATFORM_ADMIN' ? '平台管理员' : '商户用户'` 的三元只有两个分支，后端加第三种角色
（如只读审计员）时新角色会被一律显示成「商户用户」，且没有任何脚本会报。

修法是把三元提成标签表：

```js
const ROLE_LABELS = { PLATFORM_ADMIN: '平台管理员', MERCHANT_USER: '商户用户' };
const ROLE_CLASSES = { PLATFORM_ADMIN: 'is-primary', MERCHANT_USER: 'is-info' };
```

模板改成 `roleClass(row.role)` / `roleLabel(row.role)`。这处改动让「后端加角色」变成三处同时要改
（后端枚举、前端标签表、契约 enum），少改一处就有脚本报。`MIN_CHECK_DOMAINS` 从 4 提到 6。

`ManualReviewTargetType` 标 `coverage: advisory`：前端没有独立的结案对象标签表（对象类型在
结案页只做筛选下拉，取值与后端 CHECK 一致），所以不强制前端标注。

## 结果

- 域：20 → 23（`UserRole`、`ManualReviewTargetType`、`OutboxAggregateType`），
  check 域 4 → 6，explicit 域 4 → 5，总取值 52 个、15 个域要求前端标注；
- 契约：10 处 `x-enum-source: contract` → `domain:Xxx`；白名单 12 → 3 条；
- 输出：`41 个非状态 enum 字段：28 处溯源到后端枚举或 SQL（4 处真子集）、10 处溯源到状态域、
  3 处为契约自定义`；
- 六段反向验证全红（每段独立）：domain 指向不存在的域、domain 缺一个值、改回 contract 但白名单无条目、
  改回 contract 但取值等于已知域（R5）、domain 溯源数低于下限、给角色手写理由并登记白名单（R5）；
  恢复后回绿。

## 已知限制

- R5 只按集合相等判定，**集合不等但语义相关的相邻域**识别不出来（例如某字段是某域的真子集却打了
  `contract`）；子集场景仍靠 ADR 0169 的 `x-enum-subset` 与 `MIN_SUBSET` 守，不在本期范围。
- `domain:` 只覆盖状态域；枚举列里没有进 `DOMAINS` 的那部分（如 `audit_log.target_type` 这类
  自由域）仍然只能写 `contract` 或 `enum:`。
- `OutboxAggregateType` 没有建表 CHECK，取值靠显式清单 + source 存在性反证，**加第三种聚合对象时
  需要同时改清单与代码**；`check_column_domains` 的 NO_CHECK 白名单里 `outbox_event.aggregate_type`
  尚未登记，留给后续把「无 CHECK 但有语义」的列收进 R1b。
