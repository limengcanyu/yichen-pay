# ADR 0075：差异工单详情与处置时间线

## 状态

已采纳（M55-1）。

## 背景

M53 给了列表与批量处理，M54 给了账龄。工单被关掉之后，运营问「这张为什么关」时，信息分散在三处：

- 备注在 `recon_diff_ticket.remark`（批量处理后是统一填的一句话，看不出针对这一张的理由）；
- 谁在什么时候关的在 `audit_log`（`target_type='RECON_TICKET'`、`target_id=<工单号>`），但要去审计页按
  target 反查，而审计页的过滤维度是操作人 / 动作 / 商户，**没有 target**；
- 两侧金额与状态在 `recon_item`，要看只能回批次详情翻那一行。

复盘的成本不是「数据缺失」，是「三个页面来回对」。

## 决策

### 1. `GET /api/console/reconciliation/tickets/{ticketId}` 一次返回工单 + 批次摘要 + 时间线

```json
{
  "ticket": { "id": "RT-…", "batchId": "RB-…", "bizNo": "PO-…", "localAmountMinor": 1200, ... },
  "batch": { "batchId": "RB-…", "bizDate": "2026-12-20", "provider": "fake", "diffCount": 3, ... },
  "timeline": [
    {"action": "RECON_TICKET_RESOLVE", "actor": "admin", "detail": "batch:渠道账单已核对", "createdAt": "…"}
  ]
}
```

- `ticket` 直接复用列表的 `ReconTicketRow`：同一份投影、同一套字段，前端已经有类型，不需要第二套口径；
- `batch` 只给摘要（业务日、渠道、状态、总数/一致数/差异数、创建与完成时间），不塞明细——明细在批次详情；
- `timeline` 是**审计时间线**，不新建表。

### 2. 时间线只读 `audit_log`，不新建「工单流水表」

审计已经是工单状态变更的唯一留痕点（单条处理 M12 起、批量处理 ADR 0073 起都写
`RECON_TICKET_RESOLVE`，target 是工单号）。再建一张流水表等于把同一个事实写两遍，且两处一旦不一致
没人知道信哪条。

按 `(target_type, target_id)` 查、按 `created_at, id` 正序（时间线要正序，审计页是倒序）。查询放在
`ConsoleQueryRepository`，**不扩 `AuditLogRepository.list` 的过滤参数**：那是审计页的契约，
多一个维度会牵动前端筛选与 openapi，而这里只需要「某个 target 的全部记录」。

### 3. 租户切片与 404 语义沿用 ADR 0072 / 0038

商户用户只能看本商户明细（`recon_item.merchant_id`）的工单，越权与不存在**统一 404**——区分 403 等于
告诉对方「这个工单号存在，只是不给你看」。无主工单（`CHANNEL_ONLY` 且匹配不上本地单）只平台可见。

### 4. 只读，不写审计

查详情不改任何状态，不写审计（与列表、账龄一致；审计记录的是动作，不是浏览）。

### 5. 前端从列表进详情，不做编辑

列表加「工单号」列（短号 + 复制），点进 `/reconciliation/tickets/:ticketId`。详情页只读：工单信息、
来源批次（链到批次详情）、处理时间线。**处理动作仍在原处**（单条在批次详情、批量在列表），详情页不放
按钮——放一个「关单」按钮在这里，等于给「不清楚上下文就点掉」开了第四条路。

## 不做

- **不做工单编辑**（改备注 / 改状态）：状态机只有 `OPEN → RESOLVED`，改备注要重新定义「处置依据」的
  语义，另开。
- **不做时间线分页**：一张工单的处理次数是「一次」，批量处理后也只有一条，暂时不需要。
- **不做关联支付单/退款单的跳转**：`recon_item.biz_no` 是渠道口径单号，未必等于本地 `payment_order.order_no`
  （渠道独有时本地根本没有），硬跳会给出「点了 404」的链接。
- **不改表结构、不加迁移**。

## 后果

- 「这张为什么关、谁关的、依据是什么」在一个页面回答完。
- 审计页不需要新增 target 过滤维度；工单详情替它承担了按工单追溯的用法。
- `ConsoleQueryRepository` 多一个三查询组装的方法；控制器多一个 GET。
