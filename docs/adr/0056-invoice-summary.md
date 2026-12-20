# 0056 账单金额概览：一次聚合、按状态与类型分桶

- 状态：已采纳
- 日期：2026-12-20
- 关联：ADR 0052（升级补差账单）、ADR 0055（账单按类型过滤，把「聚合统计」列为另开）、
  ADR 0040（控制台账单只读列表）

## 背景

ADR 0055 加了 `kind` 过滤后，运营能只看补差账单，但看不到「补差一共收了多少」「这个月还有多少
待支付」。账单列表是分页的，前端把当页金额加起来得到的是「当页合计」而不是「全部合计」，
翻页就变，容易误导。要回答这类问题必须由服务端聚合。

## 决策

### 1. 服务端一次聚合，按状态与类型分桶

`GET /api/console/billing/invoices/summary` 一次返回：

- `totalCount` / `totalAmountMinor`：命中的账单总数与总金额；
- `byStatus`：`status` → `{count, amountMinor}`；
- `byKind`：`invoice_kind` → `{count, amountMinor}`。

实现上只打一条 `GROUP BY i.status, i.invoice_kind` 的 SQL（`ConsoleQueryRepository.invoiceSummary`），
在 Java 里把交叉表折叠成两个分桶并累加总计，不写三条聚合查询。

### 2. 过滤条件与列表对齐，但不收 `status`

`subscriptionId` / `merchantId` / `kind` 与列表同义、同拼接方式；`status` 不在查询参数里，
因为状态本身就是分桶维度，按状态过滤后 `byStatus` 只会剩一个桶。

### 3. 返回原始金额，不做净额与币种换算

金额一律是最小货币单位的原始求和，`VOID`（作废）账单也计入 `totalAmountMinor`，但在 `byStatus`
里单独成桶——要「实收」就把 `PAID` 桶取出来。不在这里做「作废抵扣」或按币种拆分：当前平台按单币种
运营，多币种聚合需要先有汇率口径，另开。

### 4. 租户切片沿用 `ConsoleSupport.tenantScope`

商户用户强制本商户，平台管理员默认全平台、可传 `merchantId` 收窄；查询不写审计（与列表一致）。
路径 `/billing/invoices/summary` 与既有 `/billing/invoices/{invoiceId}` 并存，Spring 的路径匹配
字面量优先，`summary` 不会被当成账单号；安全配置无需改动（`GET /api/console/billing/invoices/*`
已是 `authenticated()`）。

### 5. 控制台账单页顶部展示统计条

`InvoiceListView` 在筛选行上方展示四块数字：全部、待支付、已支付、补差（数量 + 金额），
随当前筛选条件刷新。只展示，不提供跳转联动。

## 不做

- **按客户或按套餐聚合**：需要新的分组维度与下钻页面，属报表需求。
- **时间区间筛选与趋势**：需要新增 `period_start` 区间参数与更多索引评估，不在本期。
- **把概览做成图表**：控制台其余页面都是表格与数字，保持一致。

## 后果

- 运营能在不分页的前提下看到「待支付合计」「补差合计」；
- 只新增一个只读端点与一个查询方法，不改表结构、不改领域模型；
- OpenAPI 新增一条 path，`OpenApiContractTest` 会要求控制器映射同步，天然防漂移。
