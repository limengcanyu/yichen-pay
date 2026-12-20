# 0055 账单按类型过滤

- 状态：已采纳
- 日期：2026-12-20
- 关联：ADR 0052（升级补差账单）、ADR 0054（降级退款）

## 背景

ADR 0052 引入 `invoice_kind` 后，同一订阅的账单列表混着「正常账期账单」和「升级补差账单」。
运营想核「这一期正账单收没收」，得自己在一屏里挑；客户问「为什么这个月多了一笔 50 元」，
也得人工翻。类型已经落在表和接口响应里，只差一个过滤入口。

## 决策

### 1. 过滤做在查询层，不在展示层

开放 API `GET /api/subscriptions/{id}/invoices` 与控制台 `GET /api/console/billing/invoices`
都加可选 `kind`（`PERIOD` / `PRORATION`）。不传即不过滤，兼容既有调用方。

不在前端过滤：分页在服务端，前端过滤会让「共 N 条」与页数对不上，也无法按类型翻页。

### 2. 端口加默认方法，JDBC 实现下推到 SQL

`InvoiceRepository` 增加
`default List<Invoice> findBySubscriptionId(String subscriptionId, InvoiceKind kind, int limit)`：
默认实现先取原列表再内存过滤（给测试桩与将来可能的实现兜底），`JdbcInvoiceRepository` 覆盖为
`WHERE subscription_id = ? AND (:kind IS NULL OR invoice_kind = :kind) ORDER BY period_start DESC LIMIT ?`，
保证 `limit` 语义在过滤之后生效。

控制台列表同理，在 `ConsoleQueryRepository.listInvoices` 的 `where` 里追加
`AND i.invoice_kind = :kind`，与既有的 `status` / `subscriptionId` / `merchantId` 拼接方式一致。

### 3. 非法枚举值由框架转 400

两个端点都直接接收 `InvoiceKind` 枚举，非法值走 Spring 的类型转换失败 → 400，
不在控制器里手写字符串校验（与既有 `status` 的宽松字符串过滤不同：状态是可变集合，类型是封闭枚举）。

### 4. 控制台列表补「类型」列与筛选

前端 `InvoiceListView` 增加「类型」列（`PERIOD → 账期`、`PRORATION → 补差`）与同维度下拉筛选，
`InvoiceQuery` 加 `kind`；账单详情已有类型展示，不改。

## 不做

- **按类型聚合统计**（例如「本期补差合计」）：属于报表需求，另开。
- **按金额或账期区间过滤**：本期只补类型一个维度，避免查询参数膨胀。
- **给 `status` 也改成枚举校验**：会改变既有调用方行为，不在本 ADR 范围内。

## 后果

- 运营可以只看补差账单核对升级收款，也可以只看正账单核对账期收款；
- 端口多一个重载，旧调用方零改动；
- OpenAPI 两个端点新增可选参数，契约测试不受影响（路径与 operationId 不变）。
