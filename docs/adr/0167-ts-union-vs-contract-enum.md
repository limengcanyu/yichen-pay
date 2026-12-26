# 0167 前端字面量联合与契约字段 enum 双向一致

- 状态：已采纳
- 日期：2026-12-26
- 关联：ADR 0151（前端类型与契约字段名）、ADR 0156（契约枚举与后端状态域）、
  ADR 0155（后端状态与前端标签表）、ADR 0165（校验脚本的空真）

## 背景

同一个取值域，仓里存在四处声明：后端枚举、契约 `enum`、前端 `types.ts` 的字面量联合、
前端标签表。前三处各有守卫——ADR 0156 守「契约 enum ↔ 后端状态域」，ADR 0155 守
「后端状态 ↔ 前端标签表」，ADR 0151 守「前端类型 ↔ 契约**字段名**」。**字面量联合的取值集合**
没有守卫：ADR 0151 的脚本只比字段名，`role: 'A' | 'B'` 与 `role: string` 在它眼里完全一样。

首跑抓到一处真实缺口：`LedgerIntegrityFinding.orderType`。

- 契约：`enum: [PAYMENT, REFUND, SETTLEMENT]`，描述写「单据类型（SETTLEMENT 是结算批次，ADR 0094）」
- 前端：`'PAYMENT' | 'REFUND' | 'SETTLEMENT' | 'MANUAL' | 'REVERSAL'`
- 后端：`ConsoleQueryRepository` 的账本巡检 SQL 里有五个 `SELECT '…' AS order_type`，
  `MANUAL`（人工补账凭证）与 `REVERSAL`（无源红冲）都是 ADR 0129 之后真会进响应的类别

前端是对的，契约漏了两个值。契约是 SDK 与外部调用方的唯一来源：按契约写校验或 `switch` 的调用方
会把人工补账与红冲当成未知类型——这类单据恰恰是「账对不上要人介入」的时候，最不能被静默丢弃。

## 决策

新增 `scripts/check_ts_enum_contract.py`，四段：

- **R1 前端 → 契约**：`types.ts` 里写成字面量联合的字段，契约同名字段必须有 `enum`。否则前端的
  取值域是孤证，谁都无法核对它是否完整。
- **R2 取值集合相等**：两侧集合必须相同，差异按方向报出后果——契约缺 = 后端真会返回、外部当成未知；
  前端缺 = TS 收窄、`switch` 永远走不到。
- **R3 契约有 enum、前端写宽类型不算错**：`string` 比 `'A' | 'B'` 宽，不丢信息；这类只计数
  （当前 31 处），用来观察精度趋势，不报错也不催改。
- **R4 下限防空真**（ADR 0165）：schema 数、带 enum 的字段数、同名结构数、前端联合数各有下限。

解析口径：

- 契约的三种 enum 写法都要认——字段内单行 `enum: [A, B]`、`properties` 里的 flow 写法
  `{type: string, enum: [A, B]}`、块状数组（`enum:` 后跟 `- VALUE`，`AuditLogRow.action` 是这种）。
- `null` 不参与比较：契约 `enum: [..., null]` 与前端 `| null` 是可空性，由 ADR 0157 守；
  这里只比取值域，避免两件事挤在一条判定里、报错时说不清是哪种漂移。

## 影响

- `docs/openapi.yaml`：`LedgerIntegrityFinding.orderType` 的 enum 补 `MANUAL`、`REVERSAL`，
  描述写明这两类一定会出现、不是错误值；`orderId` 描述从「支付单号、退款单号或结算批次号」改成
  也覆盖人工补账与红冲关联的单号。
- 新增脚本接进 CI 的 console job（与 ADR 0151 / 0152 / 0155 / 0156 / 0162 那组同处，
  它们都在比「契约 ↔ 前端 ↔ 后端」的三方关系）。
- `docs/operations.md` 增加一节说明口径与「为什么宽类型不算错」。

## 已知限制

- **只比同名结构**（沿用 ADR 0151 的取舍）：`Refund` ↔ `ConsoleRefund` 这类改名无法可靠自动配对。
- **不比「同语义字段是否都声明了 enum」**：`ReconTicketTimelineEntry.action` 是工单处置留痕的动作名，
  直接来自 `audit_log`，语义上就是那 42 个审计动作，但契约里只给了 `example`、没有 `enum`；
  `AuditLogRow.action` 则给了完整 42 值块状 enum。这类「同一语义在不同 schema 里声明粒度不同」
  需要语义匹配，本题材不覆盖，记为下一期候选。
- 前端写成宽类型（`string`）时无法校验它是否与契约 enum 兼容——只能靠 R3 的计数盯趋势。
  把某个字段从 `string` 收紧成联合是精度提升，脚本会立刻开始守它。
- 不支持跨行的类型表达式（`A\n  | B`）：当前 `types.ts` 没有这种写法，一旦出现会被当作非联合跳过，
  届时需要扩解析器（不是改判定）。
