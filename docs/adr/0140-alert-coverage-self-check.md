# ADR 0140：告警规则、语义测试、运维文档的一致性自检

## 状态

已采纳（M92）

## 背景

到 M91 为止，一条告警在仓库里同时出现在四个地方，全部靠人工同步：

| 位置 | 作用 | 漏改的后果 |
|---|---|---|
| `deploy/observability/alerts.yml` | 规则定义 | ——（其余三处的源头） |
| `deploy/observability/alerts_test*.yml` | `promtool test rules` 的语义断言 | 规则失去守护，改动无人拦 |
| `docs/operations.md` 告警处置表 | 值班时「先做什么」 | 告警响了没有处置路径 |
| `deploy/observability/grafana/dashboards/yichen-pay-overview.json` | 面板查询引用 `yichen:` 记录规则 | 面板空白或画错序列 |

M90、M91 两轮都在改这套东西，两次都依赖人工核对：`promtool check rules` 只看语法，`promtool test rules`
只看测试文件里**已经写了**的规则，两者都不会因为「新增了一条告警但没写测试」「删了一条告警但文档里还留着」
而失败。改名只改一半这种错误尤其隐蔽——测试里旧的 `alertname` 会因为 `promtool` 的
`alert_rule_test` 找不到对应规则而报错，但**文档表格**和**面板引用**没有任何机制守着。

这是典型的「可以脚本化的重复劳动」，也是本项目一贯的做法：能写成断言的不留给人眼（参见 ADR 0138 的
记录规则、ADR 0139 的规则测试）。

## 决策

### 1. 新增 `scripts/check_alert_coverage.py` 做名字级覆盖自检

脚本解析四份文件，校验五类关系：

1. `alerts.yml` 的每条 `alert` 在测试文件里有 `alertname` 断言（含长 `for` 的独立文件）；
2. 每条 `alert` 在 `docs/operations.md` 的告警处置表里有一行；
3. 每条 `record` 在 `docs/operations.md` 的记录规则表里有一行；
4. Grafana 面板所有 `expr` 里引用的 `yichen:` 序列都在 `record` 集合里；
5. 反向：测试 / 文档 / 面板里出现 `alerts.yml` 没有的名字同样报错。

只做名字集合的比对，**不碰语义**：阈值、窗口、`for`、标签对不对，仍然由 `promtool test rules` 负责。
两者分工清晰——脚本回答「有没有被覆盖」，promtool 回答「覆盖得对不对」。

### 2. 不引入 YAML 解析依赖，用锚定到行首的窄正则

`alerts.yml` 与测试文件的结构是固定的（Prometheus 规则文件的 `- alert:` / `- record:` / `- alertname:`
都在缩进下的固定位置），用 `re.MULTILINE` 锚定行首的窄正则足够，且对格式漂移更敏感（解析不到任何
告警会让脚本直接失败，而不是静默通过）。

文档表格的识别靠**两套命名约定**区分，不靠表格位置：

- 告警行：`` | `Yichen...` ``
- 记录规则行：`` | `yichen:...` ``

所以 `operations.md` 里其他表格（`yichen_rate_limit_rejected_total` 这类下划线指标名、`journal_entry`
这类表名）不会被误认。前提是这两套命名约定继续成立，写进已知限制。

### 3. CI 的 docs job 跑它，位置在 promtool 之后、文档构建之前

```yaml
- name: 校验规则、测试与文档的一致性
  run: python3 scripts/check_alert_coverage.py
```

放在 promtool 之后是因为：promtool 先保证规则本身能加载、语义断言成立；脚本再保证「四处名字对齐」。
失败信息按「缺语义测试 / 测试多余 / 缺文档 / 文档多余 / 面板引用不存在」分类逐条列出，直接指路。

### 不做什么

- 不校验告警 `summary` / `description` 文案与文档表格里的「触发条件」是否一致：那是自然语言，硬比会
  逼着文档写成规则表达式的复述，可读性反而下降。文案一致性仍由 ADR 0139 的 `exp_annotations` 逐字比对守着。
- 不校验 Grafana 面板的面板数量、标题、布局。
- 不新增 JUnit 测试：这是运维脚本，与 `scripts/e2e.sh`、`scripts/load-test.js` 同类，验证方式是在 CI
  与本地跑通 + 反向验证。

## 已知限制

1. 名字级校验不能替代语义校验。一条告警可以有 `alertname` 断言却断言错了期望值，脚本看不出来。
2. 依赖命名约定：告警名以 `Yichen` 开头、记录规则名带 `yichen:` 冒号前缀。破例会漏检（脚本会把它们
   当成「文档多余」或干脆解析不到），换名要先改脚本的正则。
3. 文档表格里同一告警写两行不会报错（集合去重）。
4. `alerts_test.yml` 里 `alertname` 出现在注释中也会被计入（当前文件无此情况）。
5. 脚本只读不写，不提供自动修复——补测试、补文档行仍然要人来写内容。

## 验证

- `python3 scripts/check_alert_coverage.py` → `[OK] 14 条告警 / 2 条记录规则：语义测试、运维文档、面板引用全部对齐`。
- 反向验证五处，全部如期变红、还原后转绿：
  1. `alerts.yml` 新增 `YichenCanaryProbe`（不动测试与文档）→ 报「缺语义测试」+「缺文档」；
  2. `alerts_test.yml` 里把 `YichenRefundProcessingStuck` 的断言全部改名 → 报「缺语义测试」+「测试多余」；
  3. `operations.md` 告警表把 `YichenChannelErrors` 改成 `YichenChannelError` → 报「缺文档」+「文档多余」；
  4. 面板 B 查询从 `yichen:lock_timeouts:threshold` 改成 `yichen:lock_timeouts:limit` → 报「面板引用不存在」；
  5. 还原全部文件后重新通过（`git status` 无残留）。
- 首轮如实记下一个无效验证：只改测试里**某一个** case 的 `alertname` 时脚本仍报 OK——因为同一告警还有
  其他 case 的断言，覆盖并未真正丢失。这是脚本的正确行为，反过来约束了验证方式（要改名就全改）。
