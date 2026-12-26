# ADR 0172：审计落库失败的可见化与列宽守卫

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M124
- 相关：ADR 0171（审计动作枚举）、ADR 0162（动作名三方一致）、ADR 0126（审计日志保留）

## 背景

审计日志是这套系统里唯一「事后追责」的凭据。它的写入路径有一个刻意的设计：

```java
try {
    auditLogRepository.insert(...);
} catch (RuntimeException e) {
    log.error("写入审计日志失败: action={}, targetId={}", action, targetId, e);
}
```

主流程已经成功（钱已经动了），不能因为留痕失败把成功改判成失败——这个取舍是对的。但代价是
**审计丢失完全静默**：只有一行 ERROR 日志，没有指标、没有告警、没有计数，日志滚过去就没人知道。

而静默丢失的触发门槛比想象中低。`audit_log` 的列宽（V11）：

| 列 | 列宽 | 当前最长实际值 | 余量 |
|---|---|---|---|
| `action` | 64 | `SETTLEMENT_MONTH_STATEMENT_BATCH`（32） | 32 |
| `target_type` | 32 | `SETTLEMENT_MONTH_STATEMENT_BATCH`（32） | **0** |
| `actor` | 128 | 登录用户名 | 大 |
| `target_id` | 128 | 业务单号 | 大 |
| `detail` | 500 | 已在 recorder 里截断到 500 | 已处理 |

`target_type` 已经**顶格**：再长一个字符，PostgreSQL 抛 `value too long for type character varying(32)`，
被上面那个 catch 吞掉，这条审计就没了。而「资源类型」是审计查询的主维度（`V007` 起的按资源过滤、
`docs/api.md` 的审计端点都按它筛），丢的那条恰好从所有按资源的视图里消失。

同类风险在 `action` 上也存在：ADR 0171 把动作收进枚举后，加一个名字超过 64 字符的常量不会有任何东西拦
——编译通过、脚本通过、上线后该动作的审计全部丢失。

## 决策

### 1. 列宽成为可校验事实：脚本从 Flyway 读，不从代码抄

`scripts/check_audit_actions.py` 新增 R7：从建表迁移里解析 `audit_log` 的
`action` / `target_type` 列宽，然后校验

- `AuditAction` 每个常量长度 ≤ `action` 列宽；
- 每个静态 `targetType` 字面量长度 ≤ `target_type` 列宽。

列宽只有一处来源（SQL），代码与脚本都读它。哪天用 `ALTER TABLE` 扩宽，脚本自动跟着走，不需要改常量。
解析失败（找不到建表语句或列宽）直接报错，不允许静默跳过。

### 2. 写入前按列宽收敛，不靠数据库抛

`ConsoleAuditRecorder` 引入 5 个列宽常量并**与 R7 同源**（脚本 R8 校验两处一致：`AuditLogRepository`
读到的列宽与 recorder 里的常量相等），写前：

- `actor` / `targetType` / `targetId` / `detail` 超过列宽 → 截断到列宽，累加
  `yichen.audit.truncated{column=…}`，并 WARN 一行（截断意味着上游写错了，但审计必须留下）；
- `action` 超长同样截断并计入同一个计数器（`column="action"`）——正常不该发生（枚举由 R7 守），
  但真发生时宁可留下一个能被计数发现的截断动作，也不要让 DB 抛掉整条审计。

### 3. 落库失败变成可告警的指标

`catch` 分支保留「不让主流程失败」的语义，但增加 `yichen.audit.write_failed` 计数器。
新增告警规则 `YichenAuditWriteFailures`（`increase(yichen_audit_write_failed_total[10m]) > 0`，`for: 1m`，
severity warning）：审计写不进去说明数据库这一侧有问题（表被锁、磁盘满、schema 漂移），必须有人看。

## 影响

- `ConsoleAuditRecorder` 构造增加 `MeterRegistry`（Spring 自动注入；测试传 `SimpleMeterRegistry`）；
- `scripts/check_audit_actions.py` 新增 R7（列宽与取值长度）与 R8（列宽常量与 SQL 一致）；
- `deploy/observability/alerts.yml` 加一条规则，`alerts_test.yml` 加对应语义测试；
  `docs/operations.md` 指标字典与告警处置各加一条；
- 单测：`AuditActionTest` 加「常量名不超过 action 列宽」，`ConsoleAuditRecorderTest` 加截断与失败计数。

## 已知限制

- 截断后的 `target_id` 无法再定位到原单据（128 字符截断）。这是接受的：单号本身不该超过 128，
  真超了说明上游生成逻辑有问题，计数与 WARN 会指出来，定位靠 `detail` 里的上下文。
- 脚本只校验**静态字面量**的 `targetType` 长度；`MANUAL_REVIEW_REVOKE` 的动态值（`PAYMENT_ORDER` /
  `REFUND_ORDER` 加后缀，最长 13）长度由运行期截断兜底，静态不判。
- 计数器只增不减，Prometheus 里用 `increase()` 看窗口内增量；不做「写入成功率」这类比率指标
  （分母是该进程内的调用次数，滚动重启后会失真）。
