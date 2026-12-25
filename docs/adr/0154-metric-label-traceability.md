# ADR 0154：告警与面板用的 label 名必须注册在对应的指标上

- 状态：已采纳
- 日期：2026-12-25
- 关联：ADR 0141（指标名可溯源到注册点）、ADR 0140（告警规则 / 语义测试 / 运维文档三者一致）、
  ADR 0139（阈值单一来源）

## 背景

ADR 0141 守住了 PromQL 里**指标名**这一层：`yichen_outbox_event{...}` 少写个 `s`，脚本会红。但
selector 里的 **label 名**没人看，而 PromQL 对不存在的 label **同样不报错**，只是返回空集：

- 面板写 `yichen_outbox_events{state="DEAD"}`，代码注册的是 `.tags("status", status)` → 面板永远空白；
- 告警写 `yichen_channel_errors_total{retriable="true"}`（少个 `a`）→ 告警永远不响；
- 反方向：把代码里 `.tags("result", result)` 改名成 `outcome`，面板的 `{result="created"}`
  同样不会让任何构建失败；
- `sum by (provider, retryable)` 这类聚合子句里的 label 写错，把结果聚成一个空组，图线消失。

M93 的脚本只按 `yichen_` 前缀匹配标识符，label 名根本不在它的解析范围里；`promtool check rules`
只校验 YAML 语法与 PromQL 语法，label 是否存在要跑起来发一次查询才知道。

## 决策

新增 `scripts/check_metric_labels.py`（纯 stdlib），把「指标 → 它的 tag 键」这张表建起来，再校验两处引用：

1. **注册表**：扫 `Counter|Gauge|Timer|DistributionSummary.builder("yichen.x.y")`，从 builder 之后
   到同一条语句的 `;`（跳过字符串与括号）里找 `.tag(...)` / `.tags(...)`，按 Micrometer 的
   **键值交替**约定取偶数位作为 label 名；同名指标多个注册点取并集。
   指标名沿用 ADR 0141 的归一化：点转下划线，反复剥离 `_total` / `_created` / `_count` / `_sum` /
   `_bucket` 等类型后缀。
2. **selector**：`metric{label="…"}` 的每个 label 必须在**该指标**的 tag 集合里。
   指标本身不在本仓注册表的（如 `up`）跳过——指标名归 ADR 0141 管，这里不重复判。
   记录规则名（`yichen:lock_timeouts:10m`）含冒号，不在 selector 正则的匹配范围。
3. **聚合子句**：`by / without / on / ignoring / group_left / group_right (...)` 里的 label 必须在
   **同一表达式里本仓指标**的 tag 并集里。

白名单（不归本仓代码管）：`job` / `instance`（来自 Prometheus 抓取配置）、`le` / `quantile`
（histogram / summary 生成）、`__name__`（保留标签）。

守卫：注册指标 ≥ 50（当前 65）、带 tag 的指标 ≥ 3（当前 9）、带标签的 selector ≥ 3（当前 6）、
聚合子句 ≥ 1（当前 2）。解析器整体失效时报错，而不是报 OK。

CI 加在 docs job「校验告警与面板引用的指标名可溯源」之后——名字和标签是同一次查询的两半，
放在一起看。

## 关键取舍

1. **按指标逐个校验 label，不用全局并集**。全局并用会让「`status` 注册在 A 指标、却写在 B 指标上」
   这种错漏过去，而这正是复制粘贴面板时最容易犯的错。
2. **聚合子句只能按「同一表达式里的指标并集」判**。`by (...)` 的 label 可能来自上游记录规则，
   静态解析拿不到；用同一表达式里的本仓指标做并集是能拿到的最大范围，拿不到的走白名单。
   代价是「记录规则产生的 label」这一类无法校验，写进已知限制。
3. **不校验 label 的值**。`{status="DEAD"}` 里的 `DEAD` 是否真是代码里会写入的枚举，需要解析
   调用点的实参，跨方法追踪成本高、误报多；值的正确性靠集成测试与 ADR 0140 的语义测试兜。
4. **白名单写死在这一个脚本里**，共 5 个，都有来源说明。放开成配置文件只会让人随手加。
5. **和 ADR 0141 分成两个脚本**。两者口径不同（一个是标识符归一化到注册点，一个是标签集合包含关系），
   合起来会让任何一个方向的失败信息都变模糊。

## 已知限制

- 只看 `alerts.yml` 与 `deploy/observability/grafana/dashboards/` 下的面板 JSON，不看 README、
  runbook 与 Grafana 里手工建的临时图表
- 聚合子句的 label 若来自记录规则（`yichen:*:*`）或 `label_replace` 新增的标签，静态解析看不到，
  会被判成「不在 tag 里」——真出现时只能走白名单并说明来源
- 不校验 label 的取值、不校验 `group_left` 的多对一基数
- 不改写 Micrometer 的公共 tag（`application` 等）：本仓没有配 `commonTags`，若将来配了需要扩白名单

## 验证

首跑：

- 注册 65 个指标，其中 9 个带 tag（`issue` / `outcome` / `provider` / `reason` / `result` /
  `retryable` / `status` / `target` / `zone`）
- `alerts.yml` 与面板共 6 个带标签 selector、2 个聚合子句、9 个 label 引用，全部可溯源，
  0 处缺陷；唯一走白名单的是 `up{job="yichen-pay"}` 的 `job`
- 反向验证六处全红并已还原：
  1. 面板 `yichen_payments_total{result="created"}` 改成 `{status=…}` → 报「已注册：result」
  2. 面板 `sum by (provider, retryable)` 改成 `retriable` → 报「不在本表达式的指标 tag 里
     （yichen_channel_errors 的 tag：provider, retryable）」
  3. 代码 `.tags("result", result)` 改名 `outcome` → 面板 5 处 `{result=…}` 一起红
  4. `alerts.yml` 的 `yichen_outbox_events{status="DEAD"}` 改成 `state` → 报
     「不在该指标的注册 tag 里（已注册：status）」
  5. 把 tag 解析正则改坏 → 触发「只有 0 个指标带 tag（守卫 3）」
  6. 把注册点正则整体改坏 → 触发「只解析到 0 个指标注册点（守卫 50）」
