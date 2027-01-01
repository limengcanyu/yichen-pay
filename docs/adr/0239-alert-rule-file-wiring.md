# ADR 0239：告警规则文件清单必须单一来源——目录 glob ↔ prometheus、CI、文档与测试文件 `rule_files`

## 背景

`deploy/observability/alerts*.yml`（排除 `alerts_test*.yml`）是 Prometheus 实际加载的告警 / 记录规则
文件清单，目前只有一份 `alerts.yml`。规则文件清单本身没有单一来源，被下面四处各自手抄：

| 位置 | 手抄内容 | 漏改的后果 |
|---|---|---|
| `deploy/observability/prometheus.yml` 的 `rule_files` | `/etc/prometheus/alerts.yml` | 新规则文件放进目录但没列进 `rule_files`：Prometheus 正常启动、容器 Up、`/actuator/health` 正常，新规则永远不评估、不告警 |
| `.github/workflows/ci.yml` `docs` job | `promtool … check rules /rules/alerts.yml` | 新规则文件不做语法校验，写坏语法也能进主干 |
| `docs/operations.md` 本地命令 | `--entrypoint promtool … check rules /rules/alerts.yml` | 运维 / 开发者照文档在本地只校验旧文件，新规则文件从没被 `check rules` 看过 |
| 每个 `alerts_test*.yml` 的 `rule_files:` | `- alerts.yml` | 语义测试只看测试文件自己引用的规则：新规则文件没列进去，`promtool test rules` 仍绿，因为它根本没加载新规则 |

ADR 0148 只检查 `prometheus.yml` 的 `rule_files` 指向的宿主文件存在（引用能不能解析），不检查
「有哪些规则文件」；ADR 0238 只守 `alerts_test*.yml` 测试文件清单，明确把规则文件清单留在判据
之外。新增第二个规则文件（例如把某组告警拆到 `alerts_extra.yml`）时，只把文件放进目录不会让
任何现有检查失败——`check_alert_coverage.py` 等静态守卫仍只读 `alerts.yml`，promtool 也只校验命令
里列出的旧文件。

## 决策

**1. 规则文件清单的单一来源是目录 glob。** 唯一清单为
`deploy/observability/alerts*.yml` 排除 `alerts_test*.yml` 后按文件名排序（至少 1 个）；每个文件必须
可解析、顶层 `groups:` 非空、不得含顶层 `tests:`（测试文件混进规则清单会被拒）。

**2. 新增第 79 个脚本 `scripts/check_alert_rule_files.py`，六段判定。** CI 在 `docs` job 的
「安装依赖」之后运行（脚本 `import yaml`，`setup-python` 3.12 不自带 PyYAML）：

- **R1 单源发现**：上述 glob 至少 1 个，每个 YAML 可解析、非空、顶层 `groups:` 为非空列表且无顶层
  `tests:`；缺文件 / 不足下限 / 结构不像规则文件退出码 2；
- **R2 Prometheus 加载清单**：`prometheus.yml` 的顶层 `rule_files` 必须是列表；条目必须是
  `/etc/prometheus/<name>.yml` 形式，映射后的文件名集合与清单相等，无重复、无漏、无多；
- **R3 CI 语法校验命令**：解析 `ci.yml` 的 `docs` job 的 `run` 文本，`promtool … check rules` 命令行
  恰好 1 条；`/rules/<name>` 参数集合与清单相等，无重复、无漏、无多；
- **R4 运维文档本地命令**：`docs/operations.md` 中 `--entrypoint promtool … check rules` 行恰好 1 条，
  文件参数序列与 CI 命令行**逐项相等**（本地复跑就是 CI 的同一条命令）；
- **R5 语义测试引用规则**：每个 `alerts_test*.yml` 的顶层 `rule_files` 列表非空；条目必须是裸文件名
  （只认 `alerts.yml` 这种，不带 `/rules/` 或 `/etc/prometheus/` 路径）；集合与规则文件清单相等，
  无重复、无漏、无多（测试文件之间顺序不限，promtool 只看引用集合）；
- **R6 自证下限（ADR 0165）**：规则文件 ≥ 1、测试文件 ≥ 2、三处命令若存在则至少 1 个文件参数；
  任一侧扫到 0 不许报 OK。

**3. 同轮把脚本接入 CI 与文档登记。** 在 CI `docs` job 的 `check_alert_test_wiring.py` 之后新增调用；
`docs/operations.md` 新增章节、脚本总数 78 → 79（`docs` job 37 → 38）、序号 26–79；同步脚本登记簿
（`check_script_registry.py`）、ADR 索引、AGENTS 表与 Roadmap、CHANGELOG。

## 首跑实测

首跑零既有漂移：

```
[OK] 告警规则文件清单单一来源：1 个规则文件（alerts.yml），prometheus.yml rule_files、CI 的 `docs` job、docs/operations.md 本地命令与 2 个测试文件的 rule_files 一致
```

开发中改掉的一个解析坑：命令正则最初写成 `\s+`，它会跨行匹配——把 `docs/operations.md` 的
`check rules` 后面文件参数删掉后，正则把下一行的 `docker run …` 吞成文件参数，报出「非法路径」
而不是「命令缺失」。改为 `[ \t]+` 后，缺参数会如实落到「命令应恰好 1 条」上。

## 反向验证

`/tmp/m191_rev.py`，33 段检查全部通过（基线 1 + V1–V27 变异 27 + P1–P3 正对照 3 + T1 下限 1 +
复位 1）：

| # | 变异 | 期望 |
|---|---|---|
| V1–V5 | `prometheus.yml` 的 `rule_files` 置空、多出额外文件、重复、路径前缀写成 `/rules/`、条目不是字符串 | exit 1 |
| V6–V9 | CI 的 `check rules` 命令改成 `check config`、多出额外文件、重复参数、出现两条命令 | exit 1 |
| V10–V13 | `docs/operations.md` 本地命令删掉文件参数、多出额外文件、重复参数、路径前缀写成 `/etc/prometheus/` | exit 1 |
| V14 | 新增第二个规则文件 `alerts_extra.yml`，四处都没接线 | exit 1 |
| V15–V18 | `alerts_test.yml` 的 `rule_files` 置空、多出额外文件、重复、`alerts_test_long_for.yml` 写成 `/rules/alerts.yml` | exit 1 |
| V19 / V20 | 规则文件删掉 `groups:` / 追加顶层 `tests:` | exit 2 |
| V21–V23 | 删除 `prometheus.yml` / `ci.yml` / `docs/operations.md` | exit 2 |
| V24 / V25 | `prometheus.yml` / 测试文件 YAML 语法写坏 | exit 2 |
| V26 / V27 | 删除唯一规则文件 / 测试文件只剩 1 个（低于下限） | exit 2 |
| P1 | 正对照：新增第二个规则文件并把 prometheus、CI、文档、两个测试文件的 `rule_files` 全部同步 | exit 0 |
| P2 | 正对照：第二规则文件时 CI 与文档同步改成逆序（prometheus 与测试 `rule_files` 集合不变） | exit 0 |
| P3 | 正对照：测试文件 `rule_files` 逆序（集合相等即可） | exit 0 |
| T1 | `MIN_RULE_FILES` 抬到 999 | exit 2 |

## 关键取舍

- **规则文件清单用目录 glob 而不是让 `prometheus.yml` 当唯一来源**：如果以 `prometheus.yml` 为准，
  新规则文件忘了加进 `rule_files` 就静默不加载，没有任何检查会失败；glob 把「目录里存在规则文件」
  当成事实，再要求四处调用清单对齐；
- **Prometheus 的 `rule_files` 不接受 glob 通配**：有人可能提议把 `rule_files` 写成
  `/etc/prometheus/alerts*.yml` 让 Prometheus 自己展开；但这样会把 `alerts_test*.yml` 测试文件也
  当成规则加载（测试文件只有 `rule_files:` 与 `tests:`，没有 `groups:`，Prometheus 启动会报错），
  且 CI `promtool check rules` 仍要显式列文件，清单并没有真正收敛；因此保持显式清单 + 静态守卫；
- **CI / 文档命令行参数只认 `/rules/`，Prometheus 只认 `/etc/prometheus/`**：两类工件对应不同挂载
  路径，混用前缀虽然文件 basename 相同，但照抄到容器里会找不到文件；解析时按上下文分别绑定前缀；
- **测试文件的 `rule_files` 只比集合**：`promtool test rules` 加载规则与顺序无关，且测试文件之间可以
  有各自的顺序；CI 与文档命令则要求逐项相等，因为文档是给人照抄的同一条命令；
- **测试文件 `rule_files` 只认裸文件名**：promtool 按测试文件所在目录解析相对路径，写成
  `/rules/alerts.yml` 在容器里碰巧存在、本地裸跑不存在，属于环境相关的第二事实。

## 已知限制

- 只守规则文件清单的**接线**（哪些文件被加载 / 被 `check rules` / 被测试引用），不校验规则文件
  内部内容；`promtool check rules` 与 `promtool test rules` 仍由 CI 的对应步骤执行；
- 多个既有静态守卫（`check_alert_coverage.py` / `check_alert_doc_facts.py` /
  `check_alert_annotation_facts.py` / `check_metric_names.py` / `check_metric_labels.py` /
  `check_metric_label_values.py` / `check_ops_doc_counts.py` / `check_dashboard_facts.py` 等）目前
  仍只读 `alerts.yml` 一个规则文件；新增第二个规则文件时它们不会自动扫描新文件，属于后续独立
  的治理项（需要先把「规则文件清单」本身抽成共享来源再改这些脚本）；
- `prometheus.yml` 的 `rule_files` 条目只校验 `/etc/prometheus/<name>.yml` 形式与清单相等，不校验
  该容器路径与 compose 卷挂载的映射；挂载路径是否正确由 ADR 0148 的 `check_observability_wiring.py`
  负责（二者共同覆盖「文件在宿主存在、路径对得上容器挂载、清单列全了」）。
