# ADR 0173：审计动作的引用侧纳入守卫

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M125
- 相关：ADR 0171（审计动作收敛成枚举）、ADR 0162（动作名三方一致）、ADR 0168（契约枚举溯源）、ADR 0172（审计落库失败的可见化）

## 背景

ADR 0171 把控制台 42 个审计动作收进 `AuditAction` 枚举，44 个调用点改传枚举，`check_audit_actions.py`
的 R5/R6 守住「枚举常量与调用点引用双向相等」。从那时起，**写入侧**的动作名是编译期保证的。

但动作名还有两处「引用侧」，都不在调用点上，因此 R5 完全看不到：

### 1. 契约里的第二份 enum

`docs/openapi.yaml` 里动作枚举出现两次：

- `AuditLogRow.action`（响应字段）—— R3 守着，42 值，与后端相等；
- `GET /api/console/audit-logs` 的 `action` query 参数 —— **从 M14 起就停在 13 个值，再没人碰过**。

也就是说契约在 42 个动作的时代仍然宣称「这个接口只允许按这 13 个动作筛选」。前端下拉给的是
42 项（`AuditLogView.vue` 的 `ACTION_OPTIONS` 同时充当标签表与筛选器），所以控制台自己看起来
一切正常；但任何按契约校验参数、按契约生成 SDK 的调用方，另外 29 个动作**永远筛不出来**，而且
拿到的是 200 + 空列表，不会报错。`check_audit_actions.py` 只读 `components.schemas`，
`check_enum_sources.py` 只扫 schema 段，两处都没有覆盖 parameters。

### 2. SQL 里的裸字面量

`ConsoleQueryRepository.countManualActions` 的三条统计 SQL 直接写死了动作名：

```sql
WHERE a.action = 'PAYMENT_RECOVER'   -- 运营总览「人工回查支付单」
WHERE a.action = 'CHARGE_RECOVER'    -- 运营总览「人工回查扣款」
WHERE a.action = 'REFUND_REPLAY'     -- 运营总览「人工重放退款」
```

再往前还有一处历史迁移：`V28__add_recon_ticket_resolution.sql` 用
`a.action = 'RECON_TICKET_RESOLVE'` 从审计回填历史工单的处理人。

四处的共同点是**脱离枚举**：枚举常量改名或删除时，编译期不报、CI 不报、脚本不报。运行时后果不是
报错而是**恒 0**——运营总览的人工介入三格永远显示「0 次」，页面看起来像「最近没人动过」，而实际
做了很多；历史工单的处理人回填为空，且因为迁移已执行，只有在新库重建时才暴露。

这两处都是同一类静默失效：**同一个取值域有多个落点，只有部分落点被守卫**。M114 守的是动作名在
后端/前端/契约三方的**取值**一致，M123 守的是写入侧的**引用**一致，本轮补的是引用侧剩下的两处。

## 决策

### 1. 契约里同一枚举的两处落点都要溯源

把 `action` query 参数的 enum 补齐到 42 个值，并加 `x-enum-source: enum:AuditAction`（ADR 0168
的溯源机制）。补齐是修数据，加溯源是让「下次再分叉」能被发现——没有溯源字段，脚本只能靠
「枚举值集合比对」发现分叉，而有溯源字段后，两处落点显式声明了「我来自同一个取值域」。

### 2. SQL 不再写字面量，改绑参数

```java
params.put("payRecoverAction", AuditAction.PAYMENT_RECOVER.name());
...
WHERE a.action = :payRecoverAction
```

三个统计复用同一个 `params` map，所以各用一个独立键名（`payRecoverAction` / `chargeRecoverAction` /
`refundReplayAction`），避免后上的键覆盖前面的。改名从此是编译期错误。

### 3. 脚本加两条规则（R9 / R10）

| 规则 | 守什么 | 失败后果 |
|---|---|---|
| R9 | 契约 `GET /api/console/audit-logs` 的 `action` 参数 enum 必须与 `AuditAction` 相等，且 `x-enum-source` 为 `enum:AuditAction`；解析不出 enum 直接报错 | 少一个值 → 该动作按契约不可筛；多一个值 → 选中后永远空列表 |
| R10 | 主代码（`yichen-pay-app/src/main`）里禁止 `action = 'X'` 形式的字面量；`db/migration/*.sql` 里的动作字面量必须命中 `AuditAction` 常量 | 主代码字面量 → 改名后统计恒 0；迁移引用未声明名字 → 新库上历史回填静默失效 |

R9 保留「解析不出就报错」的写法（ADR 0165 的空真约束）：参数改名或 schema 结构变化时，
守卫必须喊出来，而不是因为拿到空集合就静默通过。

### 4. 契约一致性也进 Java 测试

`OpenApiContractTest` 增加一例：解析契约、取 `/api/console/audit-logs` 的 `action` 参数、
断言 `x-enum-source` 与 enum 集合等于 `AuditAction.values()`。脚本在 CI 的 console job 跑，
Java 测试在 test job 跑——两个 job 互不兜底，这里刻意双写（同 ADR 0172 的列宽守卫做法）。

## 影响

- 契约：`action` query 参数 enum 13 → 42 值，新增 `x-enum-source`。`docs/openapi.yaml` 的
  paths 数、操作数不变。
- 后端：`ConsoleQueryRepository.countManualActions` 三处 SQL 改参数绑定，行为不变（同一
  `AuditAction` 常量名），只是不再硬编码。
- 脚本：`check_audit_actions.py` 新增 R9/R10、`contract_query_enum()`、`java_action_literals()`、
  `migration_action_literals()`；OK 输出增加「引用侧」一句（查询参数 enum 值数、主代码字面量处数、
  迁移字面量命中数），以证明这两条规则不是空真。
- 前端不改：`AuditLogView.vue` 的 `ACTION_OPTIONS` 本就是 42 项。
- 迁移不改：V28 已执行，字面量保留；R10 只校验它引用的名字仍被声明。

## 已知限制

- R10 只认 `action = 'X'` 这一种写法。若将来出现 `action IN ('X','Y')`、`action LIKE 'X%'` 或
  在 Java 里拼 SQL 字符串，正则扫不到。这类写法目前一处都没有，但规则没有能力覆盖它们。
- R9 只覆盖 `GET /api/console/audit-logs` 这一个参数。若将来别的接口也按动作筛选，需要把它
  加进规则——脚本里的路径是写死的，没有「自动发现所有 action 参数」的能力（自动发现的思路在
  ADR 0168 的实践里证明不可靠）。
- 迁移里的动作字面量只能校验「名字仍被声明」，无法校验「语义仍正确」：如果某个动作的语义变了
  但名字保留，V28 的回填口径会跟着漂移，这只能靠人工复核迁移。
- `x-enum-source` 加在 parameter 的 schema 上，`check_enum_sources.py`（只扫 schema 段）看不到它，
  所以溯源的一致性由 R9 与 `OpenApiContractTest` 守，不由 0168 的脚本守。
