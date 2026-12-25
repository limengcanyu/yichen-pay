# ADR 0155：状态取值与前端状态标签双向一致

- 状态：已采纳
- 日期：2026-12-25
- 相关：ADR 0141（指标名可溯源）、ADR 0151（控制台类型与契约字段）、ADR 0152（写操作请求体三方一致）

## 背景

后端状态值有两种存在形式：枚举（`PaymentStatus`、`RefundStatus`、`InvoiceStatus`、
`SubscriptionStatus`、`PlanStatus`、`PlanPriceStatus`、`PaymentMethodStatus`、`SettlementStatus`、
`InvoiceKind`）和字符串常量（`OutboxStatus`、`TicketStatus`、`MerchantStatus`、
`ManualReviewConclusion`、`DiffType`、`MonthStatementStatus`、`AgingBucket`）。

控制台展示这些值时只靠 `yichen-pay-console/src/utils/format.ts` 里的两张表：
`STATUS_LABELS`（值 → 中文）与 `STATUS_CLASSES`（值 → 颜色类），外加若干页面自己写的
局部标签表（套餐语境下 `ACTIVE` 是「在售」、账单语境下 `OPEN` 是「待支付」、结算语境下
`DRAFT` 是「草稿」——ADR 0040 / 0044 / 0057 都已经踩过「同一个值在不同语境文案不同」）。

这个链路上没有任何检查：

- 后端新增一个状态取值，前端忘了加键 → 页面直接把 `PAST_DUE` 这样的原始值印出来；
- 前端写错一个键（`PAYED` 而不是 `PAID`）→ 标签永远匹配不上，同样只显示原始值；
- 页面的局部标签表只写了一部分状态 → 该页面出现的其它状态裸奔；
- `STATUS_CLASSES` 里有标签表没有的键 → 颜色永远不生效。

四类问题的共同点：**类型检查过、构建绿、单元测试绿**，只有人看到界面才发现。这与
M92→M106 一路在追的静默失效是同一族，只是这次的「两处」是后端取值集合与前端文案表。

## 决策

新增 `scripts/check_status_labels.py`，按四条规则双向校验。

### 一、状态域注册表

脚本维护一张 `DOMAINS` 表，每项声明：域名、来源（文件或目录）、提取规则、是否要求前端标注。

- 规则 `enum`：解析 Java 枚举常量（剥注释、去构造参数、只取第一个顶层分号之前的常量区）；
- 规则 `literals`：取文件（或目录下所有 `.java`）里的大写蛇形字符串字面量。

`coverage` 缺省 `required`：该域的每个取值都必须在控制台里有中文标签。标 `advisory`
的是来源为混合文件的域（`ConsoleQueryRepository` 里混着 SQL 片段与邻域状态、
`SettlementMonthStatementServiceImpl` 里混着漂移状态与批次状态），它们的字面量集合会
带进邻域取值，只参与「前端键必须存在」的正向校验，不参与「后端每个值都要有标签」。

`exclude` 只在 `literals` 域使用，逐条写明理由。当前只有一处：`MerchantStatus` 的取值
（`ACTIVE` / `SUSPENDED`）写在 `ConsoleMerchantController` 的校验语句里，同一文件还写着
审计动作（`API_KEY_ISSUE` / `MERCHANT_QUOTA_UPDATE` …）与资源类型（`API_KEY` / `MERCHANT`），
它们不是商户状态。**豁免值必须真的出现在源文件里**，否则报「豁免失效」——避免豁免随时间
变成永久遗留。

### 二、四条规则

1. **前端 → 后端**：页面上每个大写蛇形标签键，必须能在某个状态域里找到。
2. **后端 → 前端**：`required` 域的每个取值，必须在前端某处有中文标签。
3. **局部映射完整性**：以 `LABEL(S)` 命名的对象（命名就是声明）被视为标签表；若它的键集合
   是某个 `required` 域的真子集，说明这张表漏了状态。归属域靠「该域独有的取值」判定——
   `ACTIVE` 这种多域共有的值无法归属，只有块里出现某域独有取值才认定这张表在给那个域写文案。
4. **颜色映射**：`STATUS_CLASSES` 的键必须是 `STATUS_LABELS` 的子集。

### 三、守卫

解析结果低于下限即失败（退出码 2），防止解析器悄悄坏掉后「检查通过」：
状态域 ≥ 14、域取值合计 ≥ 40、前端标签键 ≥ 50、局部映射文件 ≥ 5。

## 关键取舍

- **不做运行时校验**：在前端 `statusLabel()` 里断言「未知状态」会污染生产日志，且需要
  一份运行时才知道的后端取值清单；静态检查能拦在 PR 阶段。
- **不要求每个域都 `required`**：有些域的字面量来源本身不纯（见上），强行要求会让脚本
  需要维护越来越长的白名单，反而更容易被绕过；这类域降级为 `advisory`，仍参与正向校验。
- **局部映射按命名识别**，而不是维护「文件 → 域」绑定表：绑定表每加一个页面就要改脚本，
  而「叫 LABELS 的表就是标签表」是团队已经自然遵守的约定。
- **豁免要能被验证失效**：`exclude` 的值必须命中原始字面量，否则报错。这条规则本身在
  反向验证里被单独验证过。
- **不校验文案内容**：`ACTIVE` 在订阅语境是「正常」、在套餐语境是「在售」，两者都合法，
  语义正误无法静态判定，只保证「有标签」与「键存在」。

## 已知限制

- 只覆盖控制台（`yichen-pay-console/src`），SDK 与文档站里的状态说明不参与。
- 只识别两种写法：`KEY: '文案'` 行内映射与 `{ value: 'KEY', label: '文案' }` 数组项。
  用三元表达式或 `if` 分支直接拼文案的地方抓不到。
- 内联在模板里的硬编码文案（`v-if="row.status === 'DRAFT'"` 这类条件判断）不校验。
- 契约 `docs/openapi.yaml` 里 `status` 字段的 `enum` 与后端枚举是否一致，是另一条线，
  留给后续里程碑。

## 验证

首跑（19 个状态域、13 个 `required` 共 47 个取值、前端 61 个标签键、7 个文件 12 个局部映射、
颜色映射 30 个键）：

- 第一次跑抓到的唯一一处是 `MerchantStatus` 把审计动作与资源类型当成了商户状态——
  是脚本自身域定义不精确，改为 `exclude` 逐条豁免后收敛；
- 修正后 0 处真实缺口：13 个 `required` 域全覆盖、61 个前端键全部可溯源、12 张局部标签表
  均完整、颜色映射全在标签表内。

七处反向验证全部变红并已还原：

1. `PaymentStatus` 新增 `EXPIRED` → 「取值 EXPIRED 在前端没有任何中文标签」；
2. `STATUS_LABELS` 新增幽灵键 `PAYED` → 「在后端任何状态域里都不存在」；
3. 结算页 `SETTLEMENT_STATUS_LABELS` 删掉 `REVERSED` → 「只覆盖 4/5，缺 REVERSED」；
4. `STATUS_CLASSES` 多出 `EXPIRED` → 键不在标签表；
5. 域来源路径写错 → 守卫「来源不存在」（退出码 2）；
6. 前端键正则改坏（只认带下划线的键）→ 守卫「只解析到 48 个标签键 / 2 个局部映射文件」；
7. `MerchantStatus` 的 `exclude` 塞一个不存在的值 → 「豁免失效」。
