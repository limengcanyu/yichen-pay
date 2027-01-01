# ADR 0238：告警语义测试文件清单必须单一来源——目录 glob ↔ CI、运维文档与文件头注释

## 背景

`deploy/observability/alerts_test*.yml` 是 `promtool test rules` 的输入文件清单。目前有两份：

- `alerts_test.yml`：15 条短 `for` 规则的语义断言；
- `alerts_test_long_for.yml`：`for: 26h` 的巡检盲区规则，文件级 `evaluation_interval: 1h`。

文件清单本身没有单一来源：`deploy/observability/` 目录里的文件是事实，但下面几处各自手抄：

| 位置 | 手抄内容 | 不跟着改的后果 |
|---|---|---|
| `.github/workflows/ci.yml` `docs` job | `promtool … test rules /rules/alerts_test.yml /rules/alerts_test_long_for.yml` | 新增第三个 `alerts_test_*.yml` 放进目录但没加进命令，CI 不会执行它，绿灯只代表旧文件通过 |
| `docs/operations.md` 本地复跑命令 | 同一条 `--entrypoint promtool … test rules …` | 运维 / 开发者照文档在本地只跑两个文件，新文件里的断言从未被执行 |
| `alerts_test.yml` 文件头运行示例 | `test rules /rules/alerts_test.yml`（**既有漂移**：漏掉长 for 文件） | 照文件头复跑跳过 26 小时长 for 规则；它只在 CI 全量命令里才会被测到 |
| `check_alert_coverage.py` | `TEST_FILES = [alerts_test.yml, alerts_test_long_for.yml]` | 新文件里的 `alertname` 不会被名字级覆盖校验看到 |
| `check_alert_test_series.py` | `TEST_FILES = [alerts_test.yml, alerts_test_long_for.yml]` | 新文件里的 `input_series` 指标名不会被溯源，写错名 promtool 仍绿 |
| `check_metric_label_values.py` | `ALERT_TESTS = [alerts_test.yml, alerts_test_long_for.yml]` | 新文件里的 label 取值越界不会被发现 |
| `check_ops_doc_counts.py` | `ALERTS_TEST` + `ALERTS_TEST_LONG` 并集 | 新文件覆盖的告警不计入与 `alerts.yml` 的并集覆盖 |

后四个静态守卫把文件名硬编码在各自脚本里，添加一个测试文件要改五处（另加 CI、文档、文件头
就是八处），任何一处漏改都不会让任何现有检查失败——新增测试变成「写了一个永远不跑的用例」。
`alerts_test_long_for.yml` 的注释里写着「CI 两个文件都跑」，进一步把「只有两个」钉成手抄事实。

## 决策

**1. 文件清单的单一来源改为目录 glob。** 唯一清单是
`deploy/observability/alerts_test*.yml` 按文件名排序。四个既有守卫全部改为从 glob 取清单，
不再各自维护文件名数组：

- `check_alert_coverage.py`：`TEST_FILES = sorted(OBS_DIR.glob("alerts_test*.yml"))`；
- `check_alert_test_series.py`：同样 glob；`MIN_FILES` 下限继续充当解析退化守卫；
- `check_metric_label_values.py`：`ALERT_TESTS = sorted(OBS_DIR.glob("alerts_test*.yml"))`；
- `check_ops_doc_counts.py`：`ALERT_TEST_FILES = sorted(...glob("alerts_test*.yml"))`，
  R6 的并集改为遍历全部测试文件（`alerts_test.yml` 的短 for 文件头断言仍只读该文件，
  因为「覆盖 N 条告警 / 每条至少 M 个断言」的承诺只写在它头上）。

**2. 新增第 78 个脚本 `scripts/check_alert_test_wiring.py`，守住三处调用清单。** 五段判定：

- **R1 单源发现**：目录 glob 至少 2 个 `alerts_test*.yml`，每个文件非空且含顶层 `rule_files:` 与
  `tests:`（不是任意 `.yml` 都能混进来）；缺文件 / 不足下限 / 结构不像测试文件退出码 2；
- **R2 CI 命令**：解析 `ci.yml` 的 `docs` job 的 `run` 文本，`promtool … test rules` 命令行必须
  恰好 1 条；`/rules/<name>` 参数不得重复、不得漏清单内文件、不得多清单外文件（集合相等，顺序不限）；
- **R3 运维文档本地命令**：`docs/operations.md` 中 `--entrypoint promtool … test rules` 行必须恰好
  1 条，文件参数序列与 CI 命令行**逐项相等**（本地复跑就是 CI 的同一条命令，顺序也一致）；
- **R4 文件头注释**：`alerts_test.yml` 里 `# … --entrypoint promtool … test rules` 行必须恰好 1 条，
  参数序列与 CI 命令行逐项相等；`alerts_test_long_for.yml` 里「CI 两个文件都跑」改为
  「CI 会跑全部 `alerts_test*.yml`」，不再把数量写死；
- **R5 自证下限（ADR 0165）**：测试文件 ≥ 2、三处命令各恰好 1 条、每条命令至少 2 个文件参数；
  任一侧扫到 0 不许报 OK。

**3. 同轮修正既有漂移与接线。** `alerts_test.yml` 文件头注释的本地命令补上
`/rules/alerts_test_long_for.yml`；`docs/operations.md` 两处「两个测试文件」改为
「全部 `alerts_test*.yml`」；在 CI docs job 的「安装依赖」之后新增调用（脚本 `import yaml`，
docs job 用 `setup-python` 3.12 不自带 PyYAML，排在 `pip install -r requirements-docs.txt` 之前
会直接 ModuleNotFoundError，首轮推送的 CI docs job 因此在第 19 步失败过一次，已移到安装依赖
之后并注明原因）；同步脚本登记簿（77 → 78，docs job 36 → 37）、运维文档脚本说明、ADR 索引、
AGENTS 表与 Roadmap、CHANGELOG。

## 首跑实测

修文件头注释之前先跑新脚本，抓到 1 处既有漂移：

```
[FAIL] 告警语义测试文件清单存在 2 处不一致：
  - R4 `alerts_test.yml` 文件头注释的文件参数是 ['alerts_test.yml']，与 CI 的 ['alerts_test.yml', 'alerts_test_long_for.yml'] 不一致（照文件头复跑会漏测试文件）
  - R4 测试文件头注释 漏掉测试文件：['alerts_test_long_for.yml']（文件存在但 promtool 不会执行它）
```

补全长 for 文件后通过：

```
[OK] 告警语义测试文件清单单一来源：2 个文件（alerts_test.yml / alerts_test_long_for.yml），CI 的 `docs` job、docs/operations.md 本地命令与 `alerts_test.yml` 文件头注释三处命令一致
```

## 反向验证

`/tmp/m190_rev.py`，24 段检查全部通过（基线 1 + V1–V19 变异 19 + P1–P2 正对照 2 + T1 下限 1 +
复位 1）：

| # | 变异 | 期望 |
|---|---|---|
| V1–V4 | 文件头注释漏 long_for、多出额外文件、重复参数、整行删掉 | exit 1 |
| V5–V9 | CI 漏 long_for、多出额外文件、重复参数、test rules 步骤改成 check rules、出现两条 test rules 命令 | exit 1 |
| V10–V13 | docs 本地命令漏 long_for、多出额外文件、重复参数、参数顺序与 CI 相反 | exit 1 |
| V14 | 新增第三个 `alerts_test_extra.yml`（复制短文件）但三处命令都没接线 | exit 1 |
| V15 | 删除 `alerts_test_long_for.yml`（清单只剩 1 个，低于下限 2） | exit 2 |
| V16 | CI YAML 语法写坏 | exit 2 |
| V17 / V18 | 删除 `docs/operations.md` / 删除 `ci.yml` | exit 2 |
| V19 | 告警测试文件删掉顶层 `tests:` 块 | exit 2 |
| P1 | 正对照：新增第三个测试文件并同步 CI / docs / 注释为 3 个文件 | exit 0 |
| P2 | 正对照：三处同步改为逆序（CI 集合相同、docs 与注释逐项等于 CI） | exit 0 |
| T1 | `MIN_TEST_FILES` 抬到 999 | exit 2 |

同时实跑四个改为 glob 的既有守卫：`check_alert_coverage`（16 告警 / 2 记录）、
`check_alert_test_series`（2 文件 / 27 序列 / 20 唯一指标名）、`check_metric_label_values`
（20 个等值 matcher / 4 组穷举域）、`check_ops_doc_counts`（14 方法 / 20 定时配置键 / 全部测试
文件并集覆盖），全部 `[OK]`；`promtool test rules` 两条文件命令与新增文件前一致。

## 关键取舍

- **文件清单用目录 glob 而不是新增一个 `TEST_FILES` 常量文件**：目录里的 `alerts_test*.yml`
  本来就是 promtool 会接受的测试文件；再建一份中央清单只是把「八处手抄」变成「一处手抄 +
  七处引用」，仍然忘记登记就静默。glob 让新增文件自动进入所有静态守卫，CI / 文档 / 注释三处
  由 R2–R4 强制接线；
- **R2 只比集合，R3 / R4 才要求顺序逐项相等**：CI 的命令行只要不漏不多，文件顺序不影响
  promtool 语义；文档与注释是给人照抄的本地命令，必须与 CI 逐字一致（顺序不同会掩盖 CI 更新
  后文档没同步的情况，因此 docs 顺序与 CI 不一致判红，而三处一起改成逆序是合法正对照 P2）；
- **文件头注释也纳入守卫**：`alerts_test.yml` 是开发者最先打开的文件，它头部的运行命令漏文件
  比文档漏文件更容易误导；这处恰好是本轮发现既有漂移的地方；
- **其余测试文件头不要求重复写命令**：只要求 `alerts_test.yml` 承载唯一一份本地示例，避免新增
  文件时每个文件头都要复制一份命令（又变成新的多处手抄）；`alerts_test_long_for.yml` 的注释
  改成指向「全部 `alerts_test*.yml`」，不再写死「两个文件」。

## 已知限制

- 只认文件名形如 `alerts_test*.yml` 的测试文件；若以后把测试文件放到子目录或改成别的命名，
  glob 与 CI 参数需要一起扩展；
- 只做静态清单接线，不执行 `promtool test rules`；测试断言本身是否通过仍由 CI 的 promtool 步骤
  与本地实跑保证；
- 不校验 `prometheus.yml` 的 `rule_files` 清单与 CI `promtool check rules` 的文件参数（当前只有
  `alerts.yml` 一份规则文件，属于另一条独立事实）；
- `check_alert_coverage.py` / `check_alert_test_series.py` 等四个脚本的 glob 结果仍由各自
  `MIN_*` 下限防解析退化，但若新增文件只写合法 YAML 而没有任何断言，promtool 执行结果取决于
  promtool 自身，新脚本 R1 只保证它含 `rule_files:` 与 `tests:` 文本块。
