# ADR 0081：差异工单的处置留痕

## 状态

已采纳（M57-3）。

## 背景

工单处理只写 `status = 'RESOLVED'` 与 `remark`，人和时间散落在两处：`updated_at` 被当成处置时间（它同时被
任何后续更新改写），处理人只在 `audit_log` 的 `RECON_TICKET_RESOLVE` 里，列表页查不到、也没法按人筛选。</br>
结果是运营问「这批工单是谁清掉的」时，只能一单一单点进详情看时间线，或者去审计页翻。

## 决策

### 1. 工单表加 `resolved_by` / `resolved_at`，与 `updated_at` 解耦

`updated_at` 是「行最后一次被改」，`resolved_at` 是「这一刻被处理」——两者今天恰好相等，但语义不同，
后面任何一次备注补写都会把 `updated_at` 推后（ADR 0039 在订阅上已经踩过这个坑）。新增两列后，
处置事实有了自己的锚点。（Flyway `V28`）

### 2. 迁移里从 `audit_log` 回填历史工单

```sql
UPDATE recon_diff_ticket t
SET resolved_by = (SELECT a.actor FROM audit_log a
                   WHERE a.target_type = 'RECON_TICKET' AND a.target_id = t.id
                     AND a.action = 'RECON_TICKET_RESOLVE'
                   ORDER BY a.id LIMIT 1)
WHERE t.status = 'RESOLVED';
UPDATE recon_diff_ticket SET resolved_at = updated_at WHERE status = 'RESOLVED';
```

处理人能回填是因为控制台从一开始就把 `RECON_TICKET_RESOLVE` 连同 actor 写进了审计；时间只能近似——
审计的 `created_at` 与工单 `updated_at` 在正常路径下是同一事务的同一时刻，用 `updated_at` 更稳（审计可能
因保留期被清理，ADR 0026）。**取 `LIMIT 1` 而不是最新一条**：工单只允许 OPEN → RESOLVED 一次，理论上只有
一条；万一有历史脏数据，取最早那条与「第一次处理」的语义一致。回填不到的（审计已被清理）保持 `NULL`，
前端显示「历史工单」。

### 3. 写入只发生在 `resolveTicket` 的 OPEN → RESOLVED 那一次

`UPDATE ... WHERE id = :id AND status = 'OPEN'` 已经保证幂等，`resolved_by` / `resolved_at` 跟着这条语句一起写，
不需要第二个写入点。批量处理（`resolveTickets`）传同一个操作人。

### 4. 操作人由调用方传入，开放 API 记 `api`

`resolveTicket(ticketId, remark, operator)`、`resolveTickets(ids, remark, operator)`；旧签名保留为 default 方法
委托 `api`。控制台传 `authentication.getName()`（与 ADR 0080 的重跑留痕同一套约定）。操作人为空时存 `NULL`
而不是字符串 `unknown`——这一列可空，「不知道」就该是 NULL。

### 5. 列表加「处理人」列与 `resolvedBy` 精确筛选，不做模糊匹配

工单列表新增 `resolvedBy` 查询参数（精确等值），前端给一个输入框。不做 LIKE：处理人是有限集合，模糊匹配
只会让「zhang」同时命中 zhang 与 zhangwei；要按人聚合属于审计页的能力。

## 不做

- **不做「处理人」下拉候选接口**：候选集合需要扫全表 distinct，收益不抵一个端点；输入框够用。
- **不改工单状态机**：仍然只有 OPEN / RESOLVED 两态，不引入「处理中」。
- **不在时间线里重复写一条「已处理」条目**：审计已有 `RECON_TICKET_RESOLVE`，工单本体现在直接给出
  `resolvedAt` / `resolvedBy`，比让前端从时间线里挑更可靠。

## 后果

- 列表页直接看到「谁、什么时候」处理了工单，支持按处理人筛选；详情页对 `RESOLVED` 工单优先展示
  `resolvedAt`（缺失时回退 `updated_at`）。
- 历史工单的处理人靠一次性迁移回填，之后被审计保留期清理也不影响已回填的值。
- 已知限制：开放 API 触发的处理统一记 `api`，无法细分到密钥。
