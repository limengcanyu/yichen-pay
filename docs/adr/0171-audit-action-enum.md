# ADR 0171：审计动作收敛成枚举，动作与资源的配对关系变成可校验事实

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M123
- 相关：ADR 0162（动作名三方一致）、ADR 0168（枚举溯源）

## 背景

控制台 42 个审计动作，全部是调用点上的裸字符串：

```java
auditRecorder.record(
        authentication, "PAYMENT_CLOSE", "PAYMENT_ORDER", orderNo, "", "控制台关单");
```

`check_audit_actions` 能从这些字面量里解析出动作集合，核对「后端有前端标签」「契约 enum 相等」。
但它守不住三件事：

1. **拼错没有编译期保护**。写成 `"PAYMENT_CLOSED"` 编译通过、测试大概率也通过，审计只多一条
   谁都不认识的动作；前端标签表里没有它，界面上直接印原始值（ADR 0155 的反面）。
2. **动作与资源（`targetType`）的配对没有约束**。取第二参 `"PAYMENT_CLOSE"` 与第三参
   `"PAYMENT_ORDER"` 时，写成 `"PAYMENT"` 或 `"REFUND_ORDER"` 都不会红。`target_type` 是审计
   查询的主维度（`VARCHAR(32)`），拼错等于这条审计在按资源过滤时消失。
3. **契约里两个 `action` 字段仍是 `contract` 豁免**（`ReconTicketTimelineEntry.action` 与
   `AuditLogRow.action`，共 42 值），靠人工承诺守着——ADR 0168 的 21 条白名单里这两条是最容易
   过期的（动作一加就漏）。

## 决策

### 1. 新增 `io.github.rock.yichen.pay.app.console.AuditAction`

42 个常量，每个带一行 javadoc 说明「这个动作记录什么」。放在 app 层而不是 core：审计是运营侧概念，
不进入支付/账务领域模型。

### 2. `record` 增加按枚举接收的重载，42 个调用点改成传枚举

```java
auditRecorder.record(authentication, AuditAction.PAYMENT_CLOSE, "PAYMENT_ORDER", orderNo, "", "控制台关单");
```

新重载内部取 `action.name()`，旧签名保留（其他调用方不受影响）。动作名从此由编译器保证。

### 3. 动作与资源的配对：约束「除两个分叉动作外，一个动作只对应一个资源」

实测 42 个动作共 43 个「动作 + 资源」对，两个例外是业务上真实的：

- `MANUAL_REVIEW_MARK`：同一动作按单据类型分叉（`PAYMENT_ORDER` / `REFUND_ORDER`）；
- `MANUAL_REVIEW_REVOKE`：资源在运行期从被撤销的记录里取（`revoked.targetType() + "_ORDER"`），
  静态不可知。

脚本把这两条写进白名单（每条写明理由，命不中报「豁免失效」），其余 40 个动作只要出现第二个资源
类型就报错——这样 `targetType` 拼错成邻居类型会被抓住。

**这条约束的边界必须说清**：它只守「同一动作在不同调用点写了不同 `targetType`」。单调用点动作把
资源写成另一个**合法**类型（`SUBSCRIPTION` 写成 `INVOICE`），静态看不出来——那需要一张「动作 →
应然资源」的映射，而两者本来就不是一对一，硬建就是伪约束。这类错误由「写入后按资源过滤查得到」
的集成测试守。

### 4. 契约两个 `action` 改标 `enum:AuditAction`

`ReconTicketTimelineEntry.action`（42 值）与 `AuditLogRow.action`（42 值）从 `contract` 改为
`enum:AuditAction`，`REASONS` 删两条（21 → 19，`MIN_CONTRACT` 保持 12）。

## 影响

- 新增 `AuditAction.java`（42 常量）与 `ConsoleAuditRecorder` 的枚举重载；
- 6 个控制器 42 个调用点改传枚举；
- `scripts/check_audit_actions.py`：解析 `AuditAction.X` / `AuditAction.X.name()`、新增「枚举常量都被
  用到」「动作→资源唯一（两条白名单）」「白名单命中」三段；
- 契约两处改标，`REASONS` 删两条；
- ADR 0171 与索引、operations 文档同步。

## 已知限制

- **R6 守不到「单调用点动作把资源写成另一个合法类型」**：没有「动作 → 应然资源」的映射（也确实
  不该有，两者不是一对一），这类错由集成测试守。
- 资源类型（`targetType`）没有收敛成枚举：它是审计表的列值，`VARCHAR(32)` 里还有 `MONTH_STATEMENT`
  这种「为了短」的写法，硬建枚举会把注释里的取舍变成编译约束；本期只守「一个动作不跨资源」。
- 动作的中文说明仍在前端标签表（`format.ts` 的选项数组），与后端 javadoc 各写一份——两份的措辞
  一致性没有机器校验，也不值得（文案本来就会变）。
- 历史审计行里的动作名不做迁移：枚举只约束新写入，`audit_log` 里既有的字符串照原样保留。
