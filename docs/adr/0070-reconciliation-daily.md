# ADR 0070：对账差异按日趋势

## 状态

已采纳（M52-1）。

## 背景

对账的日常问题是「最近差错是不是在变多」，而控制台目前只有两个视角：批次列表（一条一天一批）
和单批明细（点进去看这一批的具体差异项）。运营要回答「这周和上周比怎么样」只能一页页翻批次，
翻完还得自己数 `diff_count`；差异按类型（本地多、渠道多、金额不符、状态不符）的分布更是完全看不到。

支付与退款已经在 ADR 0068 里有了按日趋势端点（`GET /api/console/stats/daily`），对账缺的是同一层
「按日聚合」。这个 ADR 只做**读侧的聚合**，不改变对账本身的产生逻辑、不动表结构。

## 决策

### 1. 一个新的只读聚合端点

`GET /api/console/reconciliation/daily?from=&to=&merchantId=`，每天一行：

| 字段 | 含义 |
|---|---|
| `date` | 业务日 |
| `batches` | 当日批次数（同一业务日可能有多个 `provider`） |
| `matched` | 一致的明细条数 |
| `localOnly` | 本地有、渠道无 |
| `channelOnly` | 渠道有、本地无 |
| `amountMismatch` | 金额不符 |
| `statusMismatch` | 状态不符 |
| `openTickets` | 当日产生、**当前仍 `OPEN`** 的差异工单数 |

和 0068 一样只给原始计数，不预计算「差异率」：分母按条数还是按金额是两种口径，
放在服务端就要为它写死一个语义，前端两个数都有，自己算更诚实。

### 2. 按 `biz_date` 归日，不用 `created_at`

对账的「日」是业务日。批次可以被重跑（`POST /batches/{id}/rerun`），重跑会换 `created_at`
但**不应该换天**——按创建时间归日会让「重跑一次」把历史某天的差异搬到今天，趋势图跟着抖。
`recon_batch.biz_date` 是 `DATE` 列，也不存在 0068 里那种 `AT TIME ZONE` 的换日问题。

### 3. 两个子查询再左连接，不用一条 join 到底

明细计数与工单计数是**两个不同粒度**：一批有 N 条明细、M 张工单，直接
`recon_batch → recon_item → recon_diff_ticket` 三表连会按工单数放大明细计数。
所以先分别按 `biz_date` 聚合，再 `LEFT JOIN` 拼起来，缺侧用 `COALESCE(..., 0)` 补 0。
`COUNT(*) FILTER (WHERE diff_type = '...')` 一次算出五种类型，不写五条 SQL。

### 4. 商户切片：`recon_item.merchant_id`，`batches` 按「含本商户明细的批次」重算

批次是平台维度（`recon_batch` 没有 `merchant_id`，见 ADR 0010 时代的设计），所以商户用户看到的
`batches` 不能直接用批次数——那会泄露「平台上今天跑了 3 个渠道」。口径与
`listMerchantReconBatches` 保持一致：`COUNT(DISTINCT batch_id)` 只数包含本商户明细的批次。

### 5. 空日补 0，默认 7 天、上限 92 天，常量抽到 `ConsoleSupport`

区间语义与 0068 完全一致（两端含、`from > to` 返回 400、只给一端时另一端按默认补齐），
校验复用 `ConsoleSupport.requireOrderedDays`。`92` / `7` 从 `ConsoleStatsController` 挪到
`ConsoleSupport`（`MAX_TREND_DAYS` / `DEFAULT_TREND_DAYS`）由两个端点共用：两个趋势页若各自定义
默认窗口，用户会看到「支付看 7 天、对账看 30 天」这种无从解释的差异。

### 6. `openTickets` 是当前快照，不是历史值

工单状态会被改（`POST /tickets/{id}/resolve`），所以「12 月 18 日这张单今天已经处理掉了」
会让 18 日那根柱子上的未处理数变小。这是有意的：运营看这张图是为了决定**现在要不要动手**，
历史处置过程由审计日志回答。ADR 和接口描述都要写明，否则下次有人当 bug 修。

## 不做

- **不按渠道（`provider`）拆列**：柱状图再多一维就读不清了；渠道差异下钻到批次列表（M52-2 的前端点柱）即可。
- **不给差异金额**：金额不符的差额目前没有「以哪边为准」的裁定，先把条数看清。
- **不内置告警**：告警仍走 `BacklogMetrics` 的工单积压指标，页面只展示。
- **不改对账产生逻辑、不加迁移**：M52-1 只加只读端点。
- **不做自定义区间选择器**：沿用 0068 的「近 7 / 30 天」两档，需要别的区间走 API。

## 后果

- 运营一眼能看到差错是「集中在某天」还是「每天都有」，点某一天进该日批次（M52-2 补批次列表的
  `bizDate` 过滤与前端下钻）。
- 端口多了一个纯读方法 `reconciliationDaily`，`ConsoleQueryRepository` 继续变长；等它超过可维护
  规模时应整体拆出只读投影类，那时一次性搬，不在这个 ADR 里预演。
- 若将来 `recon_batch` 真的加了 `merchant_id` 变成商户维度，第 4 条的 `COUNT(DISTINCT batch_id)`
  可以退化成直接 `COUNT(*)`，口径不变。
