# ADR 0120：人工结案台账

## 状态

已采纳（M78）

## 背景

M77 给了三类悬置一个「可收口」的记号（ADR 0119）：结案不动单据状态，只表达「人已经核对过渠道」。
落地方式是在支付列表、扣款尝试、退款列表三处行内给按钮，已结案的行显示结论徽标 + 撤销。
当时明确**不做结案台账页**，理由是「现有三张列表都能按单号定位，再开一页是把同一个队列拆成两半」。

M77 交付后，这个判断在三种问法上都不成立：

1. **跨跑道、跨时间的检索**。三张列表都是「按单据」组织，只显示当前生效的那一条结案。要回答
   「上周谁把哪些单结掉了、结论分布是什么」，得把三张表各翻一遍，还得记得自己翻过。
2. **结案到底有没有用**。ADR 0119 第 2 条把结案与单据自愈解耦：结案后渠道自己回调成功，单子会走出
   悬置，结案记录留着。于是存在两类生效结案——单据已收敛的（结案「兑现」了）与单据仍悬置的
   （结案变成了「消警按钮」）。这两类的比例是判断「这批单该不该继续追」的唯一依据，而三张列表
   都只显示单据，看不到这个对照。
3. **撤销历史不可见**。撤销写 `revoked_at` 三列不物理删，但三处列表的徽标只显示生效那条，被撤销的
   记录在任何界面上都看不到。留痕做了，却没有地方读。

所以 M78 补的不是又一个队列入口，而是**一张只读台账**：它按结案记录组织（不是按单据），
把「人的判断」与「单据现状」并排摆出来。

## 决策

### 1. 不建表、不加列，只加读模型

表在 V34 就有了（ADR 0119）。台账是纯读：`ManualReviewRepository` 加 `list` / `count` / `overview`
三个方法，手写 SQL，不新建表、不加索引（`idx_manual_review_created` 与
`idx_manual_review_target` 已覆盖按时间倒序与按单据查）。

不冗余 `merchant_id` 到 `manual_review`：商户归属沿单据（`payment_order.merchant_id`；
退款走 `refund_order → payment_order`）。结案时单据归属不会变，加列只会在两处口径漂移时多一个
「以谁为准」的问题（同一取舍见 ADR 0037 把 `customer_id` 留在 `subscription` 上）。

### 2. 一行 = 一条结案记录 + 单据的当前状态

```
manual_review mr
LEFT JOIN payment_order po   ON mr.target_type = 'PAYMENT' AND po.id = mr.target_id
LEFT JOIN refund_order  ro   ON mr.target_type = 'REFUND'  AND ro.id = mr.target_id
LEFT JOIN payment_order rp   ON rp.id = ro.payment_order_id
```

`LEFT JOIN` 是必需的：单据行理论上不会消失（没有物理删除路径），但台账是历史视图，不该因为某张单
被清理就整页报错——单据缺失时 `orderStatus` / `amount` / `merchantId` 为空，行本身照常显示。

每行给：结案本体（`targetType` / `targetId` / `conclusion` / `note` / `actor` / `createdAt`）+
撤销三列 + 单据现状（`orderStatus`、`stillStuck`、`amountMinor`、`currency`、`merchantId`）。

`stillStuck` 服务端算好（支付 `PAYING`、退款 `PROCESSING`），不让前端各自解释状态字符串：
三条跑道的「未完成状态」是领域知识，散在前端迟早漂移。

### 3. 汇总四个数，后两个是「结案有没有用」

`GET /api/console/manual-reviews/summary`：

| 字段 | 含义 |
|---|---|
| `active` | 生效结案数 |
| `revoked` | 已撤销数 |
| `activeStuck` | 生效结案且单据**仍**未完成 |
| `activeSettled` | 生效结案且单据**已**走出未完成状态 |

`activeStuck` 高、`activeSettled` 低，说明这批单渠道那边确实没有结果，继续追是白费功夫，
应该推动对账侧人工平账；反过来说明结案用得太早，人还没核清楚就按了按钮。
四个数一次 SQL 聚合（`COUNT(*) FILTER (WHERE ...)`），不分四个请求。

### 4. 过滤与分页

`GET /api/console/manual-reviews?targetType=&conclusion=&status=&from=&to=&merchantId=&page=&size=`

- `status` 只接受 `ACTIVE` / `REVOKED`，为空不筛（查全部历史）；这个词与单据状态无关，
  所以在台账语境里单独命名，不叫 `state` 也不复用 `status` 的旧含义；
- `from` / `to` 按 `created_at` 闭开区间（与列表的日期过滤同一写法，ADR 0066）；
- `merchantId` 仅管理员可用，商户用户的切片强制为自身（ADR 0038 的 `tenantScope`）；
- 分页复用 `ConsoleViews.PageResponse`，`ORDER BY created_at DESC, id DESC`——同一毫秒内的多条
  也要稳定排序。

### 5. 只读视图，但在行内保留撤销

台账页给生效行一个「撤销」，直接复用 `POST /api/console/manual-reviews/{id}/revoke`（M77 已有），
后端零改动。理由：撤销历史只有这个页面能看见，能看见却动不了会逼人回三张列表里找单号。
除此之外不提供任何写操作——不做批量结案、不做批量撤销、不做导出 CSV（结案量级小，翻页足够）。

### 6. 不写审计

沿 ADR 0040 的取舍：只读查询不写审计。结案与撤销本身在 M77 已各写一条
（`MANUAL_REVIEW_MARK` / `MANUAL_REVIEW_REVOKE`），台账只是同一批数据的另一个视图。

### 7. 不进开放 API、不进可靠投递

台账是控制台运营视图，商户侧的开放 API 不暴露（`/api/console/**` 已由会话鉴权保护，
`ConsoleSecurityConfig` 无需改动）；也不产生领域事件。

## 后果

- M77 的三列数据从「写得进去、看不见全局」变成可检索、可对照、可撤销回看；
  `activeStuck` / `activeSettled` 给「继续追还是去平账」一个量化依据。
- 代价一：多一条三表 join 的只读查询与一个页面。台账行数等于结案数（人工操作，量级极小），
  不比现有列表重。
- 代价二：台账与三张列表对同一张单给出两个视角（列表看单据、台账看结案）。这是刻意的：
  两者回答不同问题，任何一个被删掉都会让另一个负担两种语义。
- 代价三：`activeStuck` 没有时间维度——同一张单结案 5 分钟后仍 `PAYING` 属正常，5 天后仍 `PAYING`
  才值得看。前端按行 `createdAt` 显示「已 N 天」，服务端不引入阈值参数，避免又多一个可配口径。
