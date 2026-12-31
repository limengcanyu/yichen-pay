# ADR 0228：API 文档端点说明里的审计动作必须与后端实际记录一致

## 背景

`docs/api.md` 端点表的「说明」列手写着一批审计动作承诺：「写审计 `PAYMENT_CLOSE`」「写
`PLAN_REPRICE`」「写 `MANUAL_REVIEW_MARK`」。它与后端控制器里的
`auditRecorder.record(..., AuditAction.X, ...)` 是两份独立事实：

- 文档写了 `PLAN_REPRICE`，控制器实际记录的是另一个**合法**动作（改名或复用别的常量）：
  ADR 0162 / 0171 的三方集合守卫与 ADR 0195 的留痕守卫都不会发现这里对不上；
- 文档把动作名拼成 `PLAN_REPRICEE`（不在枚举里）：审计页按真实动作名筛选，照文档写的名字永远查不到；
- 文档表格漏写某个写入口的审计动作：运营看 API 参考时不知道这个入口会留痕，审计排查少一条线索；
- 端点说明声称写某个动作，但该端点实际是只读查询（抄错行）：文档说会写审计，后端不会。

M114 / M123 / M147 守的是审计动作在「后端 / 前端 / 契约」三方一致以及每个写入口真的留痕，
没有任何脚本比对 `docs/api.md` 端点表里写出来的动作名。

## 决策

新增第 71 个校验脚本 `scripts/check_api_doc_audit_actions.py`（纯标准库，只读）：

- **R1 端点表逐行**：解析 `docs/api.md` 表格中 `| 方法 | 路径 | 说明 |` 行，按「方法 + 归一化路径」
  匹配 `check_console_tenant_scope.read_endpoints()` 的控制台映射；说明里 `写审计 \`X\`` / `写 \`X\``
  声明集合必须等于该端点 `auditRecorder.record(...)` 实际记录的动作集合（双向：漏写、多写、写错都报）；
  说明里出现动作声明但路径不在控制台映射里同样报错；
- **R2 全篇声明可溯源**：`docs/api.md` 全文每处 `写审计 \`X\`` / `写 \`X\`` 的 X 必须是
  `AuditAction` 枚举常量（拼错或已删除即红）；
- **R3 自证下限（ADR 0165）**：docs 端点行 ≥ 60、匹配控制台映射 ≥ 30、带动作控制台端点 ≥ 12、
  表格动作声明 ≥ 12、全篇声明 ≥ 18、AuditAction 枚举 ≥ 30、控制台映射 ≥ 80；解析退化 / 缺失文件 /
  低于下限退出码 2，声明与代码不一致退出码 1。

解析器复用 `check_api_doc_contract.norm`、`check_console_tenant_scope.read_endpoints`、
`check_console_write_audit.record_actions` 与 `check_audit_actions.enum_constants`，不另写一套 Java
解析或枚举读取。

## 首跑盘点（发现 7 处既有漂移）

首跑报出 7 行已列在端点表里的控制台写入口没有写出实际审计动作，已同步补进 `docs/api.md`：

| 端点 | 后端实际动作 |
|---|---|
| `POST /api/console/plans` | `PLAN_CREATE` |
| `POST /api/console/plans/{planId}/archive` | `PLAN_ARCHIVE` |
| `POST /api/console/refunds/{refundNo}/replay` | `REFUND_REPLAY` |
| `POST /api/console/reconciliation/tickets/resolve` | `RECON_TICKET_RESOLVE` |
| `POST /api/console/reconciliation/batches/{batchId}/rerun` | `RECON_BATCH_RERUN` |
| `POST /api/console/billing/charge-attempts/{paymentOrderId}/retry` | `CHARGE_RETRY` |
| `POST /api/console/billing/charge-attempts/{paymentOrderId}/recover` | `CHARGE_RECOVER` |

补后实测：69 行端点 / 37 个匹配控制台映射 / 15 个带动作控制台端点 / 15 条表格声明 /
21 处全篇声明 / 46 个 AuditAction 枚举 / 104 个控制台映射，全部一致。

## 反向验证

`/tmp/m180_rev.py`，16 段变异 + 基线绿 + 复位后绿（16/16）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 文档把 `PAYMENT_CLOSE` 写成另一个合法动作 `MANUAL_REVIEW_MARK` | exit 1 |
| V2 | 文档把 `PLAN_REPRICE` 拼成 `PLAN_REPRICEE` | exit 1 |
| V3 | 文档删除 `charge-attempts/{...}/recover` 的审计动作声明 | exit 1 |
| V4 | 只读端点 `GET /api/console/plans` 的说明声称写 `PLAN_CREATE` | exit 1 |
| V5 | 后端把 `PLAN_CREATE` 换成 `PLAN_ARCHIVE` | exit 1 |
| V6 | 后端把 `CHARGE_RETRY` 换成 `CHARGE_RECOVER` | exit 1 |
| V7 | 正文散文里的 `REFUND_REPLAY` 拼错 | exit 1 |
| V8 | 文档与后端同步把 `PLAN_REPRICE` 改成 `PLAN_PRICE_MIGRATE`（正对照） | exit 0 |
| V9 | `MIN_DOC_ROWS` 抬高 | exit 2 |
| V10 | `MIN_CONSOLE_ROWS` 抬高 | exit 2 |
| V11 | `MIN_ACTION_ROWS` 抬高 | exit 2 |
| V12 | `MIN_TABLE_CLAIMS` 抬高 | exit 2 |
| V13 | `MIN_ALL_CLAIMS` 抬高 | exit 2 |
| V14 | `MIN_ENUM` 抬高 | exit 2 |
| V15 | `MIN_ENDPOINTS` 抬高 | exit 2 |
| V16 | `docs/api.md` 缺失 | exit 2 |

## 关键取舍

- **只强制已列在端点表里的控制台端点**：`docs/api.md` 的控制台端点按索引列出（ADR 0181 明确不强制
  全列），不要求为文档未列出的控制台写入口新增动作说明，避免把 API 参考变成全量 OpenAPI 副本；
- **动作声明只认「写 / 写审计」句式**：`docs/api.md` 还有大量 `JE-MANUAL-...`、状态名、字段名等
  大写 token，不按 `AuditAction` 枚举交集硬匹配，而是按声明句式提取；未知动作由 R2 抓，不会把
  状态名误判为审计动作；
- **全篇 R2 与逐行 R1 分工**：表格行比「声明集合 == 实际动作集合」，散文只检查动作名可溯源到枚举
  （散文没有「这条边对应哪个端点」的结构，强行归属会制造假红）；
- **不检查动作对应的资源类型**：`targetType` 配对由 ADR 0171 的 R6 守，文档说明不承担资源契约。

## 已知限制

- 只解析 `docs/api.md` 的标准三列表格行；说明列里拆分目标动作的写法（如 `写审计 \`A\` / \`B\``）
  第二个动作不会被行级正则抓成声明，需要同时出现在表格或改写成两处标准句式；
- 散文只验证动作名在枚举里，不验证它对应哪个端点或是否与代码一致（散文归属不可静态判定）；
- 不覆盖 `README.md`、`docs/quickstart.md` 等其它文档里的审计动作叙述，也不检查动作名与资源类型配对；
- 不检查未出现在 `docs/api.md` 端点表里的控制台写入口的审计动作说明。

## 影响

- 新增第 71 个脚本 `scripts/check_api_doc_audit_actions.py`，接进 CI 的 `console` job
  （紧随 `check_audit_actions.py`）；
- `docs/api.md` 7 行端点说明补写实际审计动作；
- `docs/operations.md` 新增本节说明并同步脚本总数 70 → 71、分布 `docs` 33 + `console` 38、
  序号 26–71；ci.yml 注释 70 → 71；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。
