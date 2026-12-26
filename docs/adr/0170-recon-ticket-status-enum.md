# ADR 0170：差异工单状态建成枚举并纳入状态机文档

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M122
- 相关：ADR 0164（状态机文档与白名单双向）、ADR 0156（契约状态域）、ADR 0169（差异类型枚举）

## 背景

差异工单是「对账出问题后唯一的人工出口」：`OPEN` 表示还没人处理，`RESOLVED` 表示已核销。这个状态
在后端是两个散落的字符串常量——`ReconciliationServiceImpl` 的 `private static final String OPEN` /
`RESOLVED`，加上 `BacklogMetrics` 里另一份 `List.of("OPEN", "RESOLVED")`；在契约里是 `enum: [OPEN, RESOLVED]`；
在状态机文档里**根本没有这一节**。

三处后果，都是静默的：

1. **工单状态没有状态机**。`OPEN → RESOLVED` 是单向的（ADR 0073 批量处理时已 `RESOLVED` 的算 `skipped`），
   但这条约束只体现在两处 `if (RESOLVED.equals(...))` 分支里，没有任何白名单承载，也没有测试断言
   「RESOLVED 不能再回 OPEN」。写一个「重开」路径不会有任何东西拦。
2. **文档漏了一个域**。`check_state_machine_doc` 只认带 `Map<X, Set<X>> ALLOWED` 的 core 枚举，
   工单状态没有枚举，于是「哪些状态迁移合法」这件事在文档、白名单、测试三处都不存在。
3. **监控口径另抄一份**。`BacklogMetrics` 的 `TICKET_STATUSES` 手写两个字符串，与服务的常量各自维护；
   新增一个状态（比如 `IGNORED`）时，指标会静默少一类，而告警阈值看不出少。

## 决策

### 1. 新增 `core.reconciliation.ReconTicketStatus`

`OPEN` / `RESOLVED` 两个常量 + `Map<ReconTicketStatus, Set<ReconTicketStatus>> ALLOWED`：

| 当前 | 目标 |
|---|---|
| `OPEN` | `RESOLVED` |
| `RESOLVED` | 无（终态） |

带 `canTransitionTo` / `isTerminal`，与 `PaymentStatus` 同形。

### 2. 两个消费点改成从枚举取值

- `ReconciliationServiceImpl`：删掉 `OPEN` / `RESOLVED` 两个字符串常量，构造工单传
  `ReconTicketStatus.OPEN.name()`，两处「已解决则跳过」判断改 `ReconTicketStatus.RESOLVED.name().equals(...)`；
- `BacklogMetrics.TICKET_STATUSES` 改成 `Arrays.stream(ReconTicketStatus.values()).map(Enum::name).toList()`
  ——新增状态自动进指标，不再手抄。

`ReconTicket.status` 仍是 `String`（JSON 形状与表列都是字符串，同 ADR 0169 对 `diffType` 的取舍）。

### 3. 文档与守卫同步

- `docs/state-machine.md` 新增「## 差异工单」一节：两行迁移表 + 终态 `RESOLVED` + 「`RESOLVED` 不回
  `OPEN`，要重开只能新建工单」的说明；
- `check_state_machine_doc.py` 的 `SECTION_ENUM` 加 `"差异工单": "ReconTicketStatus"`，`MIN_ENUMS` 6 → 7、
  `MIN_DOC_ROWS` 28 → 30（新增一节两行：`OPEN → RESOLVED` 一行，`MIN_DOC_ROWS` 取真实值留一点余量）；
- `check_status_labels.py` 的 `TicketStatus` 域从 `BacklogMetrics` 的字面量改到枚举——`TICKET_STATUSES`
  改成从枚举取值后，那个域再也解析不到字面量，不改来源会让这条守卫直接失效（M121 已踩过一次）。

### 4. 批次状态这次不建枚举

`BatchSummary.status` 恒为 `COMPLETED`——只有一个取值，建枚举等于一个常量加一张空迁移表，
既证明不了迁移约束，也守不住任何东西；真要防的是「批次没跑完就落库」，而那是 `insertBatch` 的
事务边界问题，不是状态机。等出现第二个值（`RUNNING` / `FAILED`）再建，本期写进已知限制。

## 影响

- 新增 `core/reconciliation/ReconTicketStatus.java` 与单测（ALLOWED 双向、终态、name 稳定）；
- `ReconciliationServiceImpl` 少两个字符串常量；
- `BacklogMetrics` 的状态列表改为枚举派生；
- `docs/state-machine.md` 多一节、`check_state_machine_doc.py` 多一个域、`check_status_labels.py` 换一个域来源；
- ADR 0170 与索引、operations 文档同步。

## 已知限制

- `ReconTicket.status` 仍是 `String`，编译期不保证没人再塞裸字符串（构造点已收敛到一处）；
- 批次状态只有一个取值，暂未建模，`recon_batch.status` 仍是无约束字符串；
- 工单状态没有开通「重开」路径：`RESOLVED` 是终态，要重开只能新建工单——这是业务决定，不是遗漏。
