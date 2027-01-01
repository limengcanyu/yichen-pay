# ADR 0240：静态守卫必须读取全部告警规则文件——共享清单入口 + 禁止单文件硬编码

## 背景

ADR 0239 把「有哪些告警规则文件」收敛为目录 glob：`deploy/observability/alerts*.yml`（排除
`alerts_test*.yml`），并核对 `prometheus.yml` 的 `rule_files`、CI `promtool check rules`、
`docs/operations.md` 本地命令与每个 `alerts_test*.yml` 的 `rule_files` 四处接线。但它在「已知限制」
里明确记下：多个静态守卫仍各自只读 `alerts.yml` 一个规则文件。

盘点 `scripts/check_*.py` 发现 11 个守卫硬编码 `ALERTS = ROOT / "deploy/observability/alerts.yml"`，
新增第二个规则文件（例如把某组告警拆到 `alerts_extra.yml`）后它们全部静默漏扫新文件：

| 守卫 | 只读 `alerts.yml` 时漏掉的内容 |
|---|---|
| `check_alert_coverage.py` | 新规则文件里的告警 / 记录规则逃过「告警 ↔ 语义测试 ↔ 运维文档 ↔ 面板」覆盖校验 |
| `check_alert_annotation_facts.py` | 新文件里 summary / description 写死的阈值、窗口、`for` 时长漂移无人拦截 |
| `check_alert_doc_facts.py` | 新文件里的告警缺失于运维文档表、文档触发条件与规则不一致不会被发现 |
| `check_dashboard_facts.py` | 新文件里引用不存在面板标题「面板『…』」不会被发现 |
| `check_metric_label_values.py` | 新文件里 label 取值（如 `status="ZZZ_BAD"`）不在代码取值域内不会被发现 |
| `check_metric_labels.py` | 新文件里未知 label 名不会被发现 |
| `check_metric_names.py` | 新文件里不存在的 `yichen_*` 指标名不会被发现 |
| `check_observability_wiring.py` | 新文件里 `job` / `instance` 选择器对不上抓取目标不会被发现 |
| `check_ops_doc_counts.py` | 新文件里的告警不进入总数，运维文档的告警数量断言漏算 |
| `check_scheduled_failures.py` | 把定时任务失败告警迁到新文件后，告警接线检查会误报「没有告警盯着它」 |
| `check_server_port.py` | 新文件里重复写错的 `app:端口` 不会被发现（测试文件同理仍只查短测试文件） |

这些守卫逐个手写路径，且 `check_alert_rule_files.py` 自身也用了一份独立的 glob 实现；如果有人新增
规则文件、接线 Guard 全部对齐，但漏改这些内容型守卫，CI 仍然全绿，新规则文件里的告警事实完全在
防守之外（静默失效）。

## 决策

**1. 规则文件发现的单一入口抽成共享模块 `scripts/observability_rule_files.py`。**
它不属于 `scripts/check_*.py` 校验脚本（不进脚本登记簿、不改脚本总数 79、不被 CI 直接调用），
只暴露两个函数：

- `rule_files()`：按文件名排序返回 `deploy/observability/alerts*.yml` 排除 `alerts_test*` 的全部
  `Path`；一个都没有时打印 `[FAIL]` 并以退出码 2 退出（防止目录改名 / 命名变更后退化成空集）；
- `all_text()`：把全部规则文件内容按换行拼接，供按行扫描的守卫复用。

`check_alert_rule_files.py` 也改为调用 `obs_rules.rule_files()` 再保留自己的自证下限检查，
保证「规则文件有哪些」只有一处实现。

**2. 11 个内容型守卫全部改为按共享清单读取，并保留原有语义与自证下限。**

- 按行解析的 `check_alert_annotation_facts.py` / `check_alert_doc_facts.py` /
  `check_scheduled_failures.py` / `check_dashboard_facts.py` 用 `obs_rules.all_text()`；
- 需要逐文件位置或逐文件循环的（`check_alert_coverage.py` / `check_metric_names.py` /
  `check_metric_labels.py` / `check_metric_label_values.py` / `check_observability_wiring.py` /
  `check_ops_doc_counts.py`）改为遍历 `obs_rules.rule_files()`，报错位置带真实文件名
  （如 `alerts_extra.yml:37`）而不是固定 `alerts.yml`；
- `check_server_port.py` 的告警 `app:端口` 检查由「每个文件恰好 1 处」收敛为「全部规则文件合计恰好
  1 处」+「全部 `alerts_test*.yml` 合计恰好 1 处」：告警文案 `app:8080` 只出现在 AppDown 说明里，
  若要求每个新规则文件都出现一次，单纯拆文件就会被误杀；改为跨文件合计后拆文件语义不变、重复端口
  仍会被拦截。顺手把它硬编码的单个 `alerts_test.yml` 改为 `alerts_test*.yml` glob，补上 ADR 0238
  漏掉的这个测试文件消费者。

**3. 在 `check_alert_rule_files.py` 增加 R7，禁止静态守卫回退为单文件硬编码。**
R7 扫描 `scripts/check_*.py` 每一行的赋值语句，若出现形如
`ALERTS_OLD = ROOT / "deploy/observability/alerts.yml"` 的单规则文件路径常量即退出码 1；并设
`MIN_GUARD_SCRIPTS = 50` 自证扫描到的校验脚本数量（目录或命名变更导致扫到 0 时退出码 2）。
脚本 docstring 与 `docs/operations.md` 同步记为七段判定。

**4. 文档与索引同步。** 新增 ADR 0240 与索引行；`docs/operations.md` 新增 M192 章节并把 ADR 0239
章节的判定表补上 R7 链接；AGENTS 里程碑表、进度分支、README Roadmap 与 CHANGELOG `Unreleased`
各加 M192 一条。脚本总数仍为 79（不新增 `check_*.py`）。

## 首跑实测

首跑 12 个受影响守卫全部 `[OK]`，零既有漂移：

```
告警规则文件清单单一来源：1 个规则文件（alerts.yml）
告警 16 条 / 记录规则 2 条；语义测试、运维文档、面板引用全部对齐
告警注解：16 条告警 / 16 条双注解；summary 数字断言 8 条 / 12 处
运维文档告警表：16 条告警 / 16 行
面板手写事实：11 块面板 / 14 个 @Scheduled 方法
label 取值全部可溯源：20 个等值 matcher、14 个取值、4 组穷举域
label 名全部可溯源：12 个带 tag 指标 / 6 个 selector / 10 个 label 引用
注册指标 71 个：规则文件的 19 个、面板的 11 个引用全部可溯源
观测栈内部引用一致（6 类引用全部命中）
运维文档与告警测试数量一致：告警规则文件共 16 条
14 个 @Scheduled 方法各自恰好一次计数
服务端口单一来源：8080 / 5173 / 观测栈 app 端口 3 处、应用端口消费者 9 处均一致
```

## 反向验证

`/tmp/m192_rev.py`，31 段检查全部通过（基线 12 + 变异 16 组 / 19 段）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| 基线 12 | 12 个受影响守卫逐个运行 | exit 0 |
| V1 | 给 `check_alert_coverage.py` 追加 `ALERTS_OLD = ROOT / ".../alerts.yml"` | `check_alert_rule_files.py` exit 1（R7 命中） |
| V2 | `MIN_GUARD_SCRIPTS` 改为 999 | exit 2（R7 下限自证） |
| V3 | 隐藏唯一规则文件 `alerts.yml` | `check_metric_names.py` exit 2（共享入口自证） |
| V4–V12 | 目录里新增第二个规则文件 `alerts_extra_probe.yml` 分别触发覆盖 / 注解 / 文档 / 面板引用 / 指标名 / label 名 / label 值 / 抓取选择器 / 文档计数 9 个守卫 | 各自 exit 1，且报错点名新文件或探针内容 |
| V13 | 第二规则文件追加 `app:9999` | `check_server_port.py` exit 1，输出同时列出 `alerts.yml 8080` 与 `alerts_extra_probe.yml 9999` |
| V14 | 正对照：把 `alerts.yml` 的 `app:8080` 移到第二规则文件（改成 `app:PORT_PLACEHOLDER`） | `check_server_port.py` exit 0（跨文件合计） |
| V15–V15d | 正对照：把 YichenScheduledJobFailures 整条规则移到第二规则文件 | 定时失败接线 / 指标名 / 告警覆盖 / 文档事实 4 个守卫全部 exit 0（读到了新文件） |
| V16 | 新增第二个规则文件但不接线 prometheus / CI / docs / 测试 `rule_files` | `check_alert_rule_files.py` exit 1 |

## 关键取舍

- **共享「发现清单」而不是让每个脚本各自 glob**：各自写 `glob("alerts*.yml")` 时排除测试文件、
  排序、空集退出码的口径会再次漂移；抽成非 `check_*.py` 模块后，脚本登记簿不需要为帮助模块登记
  ADR / 序号，但 `check_alert_rule_files.py` 的 R7 仍能守住「有人绕开共享入口重新硬编码」；
- **R7 只扫赋值语句而不是全篇搜 `alerts.yml` 字样**：`check_alert_rule_files.py` 自身的报错文案、
  文档字符串、ADR 说明必然出现 `alerts.yml`，全篇字符串匹配会误报；赋值语句模式精准对应
  「单文件路径常量」的回归方式；
- **`check_server_port.py` 的告警端口检查改为跨文件合计**：若坚持「每个规则文件各有 1 处
  `app:端口`」，新增一个不含 AppDown 说明的记录规则文件就会红；跨文件合计既能发现重复端口，
  也不把拆分文件当成原罪；
- **不新增第 80 个脚本**：M192 是在既有守卫内收口读取入口，`check_alert_rule_files.py` 只扩 R7
  一段；新增独立脚本会重复「扫描所有 check 脚本」的职责，反而容易让新守卫自己不受 R7 约束。

## 已知限制

- `ALERTS_TEST` 这几个显式指向短语义测试文件 `alerts_test.yml` 的引用保留原样
  （`check_ops_doc_counts.py` 文件头「覆盖 N 条告警」、`check_scheduled_failures.py` 该告警的语义测试
  断言、`check_image_coordinates.py` Prometheus tag 注释）：它们语义上针对某条特定断言所在的文件，
  不是「规则文件清单」，改成遍历全部测试文件反而会让「文件头声明只属于短测试」失去锚点；
- R7 只守「路径常量赋值」形态，若有人把 `alerts.yml` 直接内联进 `read_text` / `Path` 调用则扫不到；
  当前 11 个守卫的模式已全部改成共享入口，且后续新增守卫可直接复制现有写法，必要时再扩展 R7；
- 规则文件内容之间的跨文件引用（如一个文件里的告警引用另一个文件里的记录规则）现在会被
  `all_text()` / 逐文件全量收集覆盖，但 promtool 的加载顺序与重复定义仍由 CI 的
  `promtool check rules` / `promtool test rules` 最终把关（与 ADR 0239 分工一致）。
