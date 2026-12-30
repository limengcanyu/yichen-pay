# ADR 0216：运维文档与告警测试注释里写死的数量必须对得上单一来源

## 背景

`docs/operations.md` 与 `deploy/observability/alerts_test.yml` 的文件头里写着一批「现在有多少」：
`@Scheduled` 方法几个、几个类、几个 task、默认几个真的在跑、几个 cron 带 zone、几个定时配置键、
`alerts_test.yml` 覆盖几条告警、每条至少几个断言。它们和面板标题里的「应装 14」一样，是**手抄的
第二事实**：源码或规则一改，数字不会跟着变，也没有任何构建会失败：

| 失败形态 | 现象 | 现有守卫 |
|---|---|---|
| **告警覆盖数漂移** | 新增一条告警、测试照写，`alerts_test.yml` 头仍写「覆盖 14 条告警」；某条告警只写「会触发」没写「不触发」，头里却写「每条至少两个断言」 | ADR 0140 只查名字级覆盖（有没有被 `alertname` 提到），不读注释里的数字，也不分「不触发 / 触发」两类断言 |
| **定时任务数字漂移** | 加一个 `@Scheduled` 方法、加一个 `@ConditionalOnProperty` 开关、把某个任务从「跑」改成「早退」，文档仍写「14 个方法（9 个类）」「8 个被关掉、2 个早退」 | ADR 0208 / 0210 只守 task 名与矩阵表的三态，不读正文里的计数；ADR 0163 只比表达式与毫秒值 |
| **定时配置键表漂移** | 加一行配置键、删一行、或键名写错（yml 里没有），句子里仍是「20 个定时配置键」，表多一行少一行都无人管 | ADR 0163 只要求注解键被文档覆盖，不读清单表的行数与「全部列在这里」这句话本身 |

**首跑抓到既有漂移 3 处**（`alerts_test.yml` 只有 13 条短 for 规则、`覆盖全部 14 条告警` 和
「每条至少两个断言」这三个承诺，都在规则从 13 → 16 的过程中留在了旧值上）：

1. `docs/operations.md`：「`alerts_test.yml`（13 条短 for 规则）」——该文件实际断言 15 条告警
   （`alerts.yml` 共 16 条，另 1 条 `for: 26h` 的巡检盲区规则在 `alerts_test_long_for.yml`）；
2. `alerts_test.yml` 文件头：「覆盖全部 14 条告警」——本文件覆盖 15 条、两文件并集 16 条；
3. `alerts_test.yml` 文件头：「每条至少两个断言：条件未满足时不触发、满足且经过 for 之后触发」——
   `YichenChannelErrors` 与 `YichenLockTimeouts` 各自只有一条「触发」断言，**没有任何「不触发」断言**
   （只写「会响」挡不住「永远响」：阈值写错、`for` 写错都仍然绿）。

## 决策

新增第 59 个校验脚本 `scripts/check_ops_doc_counts.py`，只读 `docs/operations.md`、
`deploy/observability/alerts.yml`、两个告警测试文件与 Java 源码，判定八段：

- **R1 方法数与类数**：`docs/operations.md`「N 个 `@Scheduled` 方法（M 个类）」的 N 必须等于去注释后
  `@Scheduled` 注解数、M 等于含该注解的文件数（注解可跨行，文件数按出现去重）。
- **R2 task 字面量**：「N 个 task 名（与 N 个方法体里的字面量逐条对应）」的第一个 N 必须等于
  `jobMetrics.failed("…")` 的不同 task 名数（复用 ADR 0210 的 `FAILED` 正则），第二个 N 必须等于
  R1 的方法数（每个方法体挂一个字面量）。
- **R3 默认三态**：「默认部署只有 N 个任务真的在跑（ADR 0210）：T 个里的 M 个被
  `@ConditionalOnProperty` 关掉、K 个 bean 在但方法体第一句就 `return`」四个数必须等于从代码形态 +
  yml 默认值推导的结果——直接复用 ADR 0210 的 `expected_state()` / `file_facts()` /
  `props_prefixes()`，按「每个 task 字面量所在文件的形态」归类计数，不另写一套推导。
- **R4 注解形态**：「N 个 cron 型注解」与「M 个 `fixedDelayString` 任务」必须等于 `@Scheduled`
  注解块的属性形态计数，且 `cron + fixedDelay == R1 的方法数`（新增第三种形态时 R4 会红，提示脚本
  要先认全）。
- **R5 定时配置键清单**：「N 个定时配置键全部列在这里」的 N 必须等于紧随其后的清单表数据行数；
  行键不重复、都在 `application.yml` 有定义，且 `@Scheduled` 引用的键（ADR 0163 的
  `scheduled_keys()`）**全部在表里**——「全部列在这里」是双向的。
- **R6 告警条数**：「`alerts_test.yml`（N 条短 for 规则）」的 N 必须等于该文件断言过的不同
  `alertname` 数；且 `alerts_test.yml` 与 `alerts_test_long_for.yml` 的 alertname 并集必须等于
  `alerts.yml` 的告警集（新增告警忘写测试、删告警忘删测试都红）。
- **R7 测试文件头的承诺**：「覆盖 N 条告警」的 N 必须等于该文件的不同 `alertname` 数；
  「每条至少 M 个断言」的 M 必须成立，且每条告警**同时**有「不触发」（`exp_alerts: []`）与
  「触发」（非空 `exp_alerts`）两类断言——只有一类时直接报缺哪一类。
- **R8 自证下限（ADR 0165）**：`@Scheduled` 方法 ≥ 12、告警 ≥ 10、短 for 规则 ≥ 10、定时配置键表
  ≥ 15 行、带断言的告警 ≥ 10；七个数字句式各须命中**恰好一次**（0 次＝措辞被改、2 次＝复制了一份，
  守卫失去锚点直接判红）。源码 / 告警解析不到下限退出码 2，业务不一致退出码 1。

**同轮修法**：文档「13 条短 for 规则」→ 15；`alerts_test.yml` 头改成「覆盖 15 条告警（第 16 条
`for: 26h` 的巡检盲区规则在 `alerts_test_long_for.yml`），每条至少 2 个断言：条件未满足时不触发、
满足后触发（有 for 的经过 for 之后触发）」；给 `YichenChannelErrors`（每分钟 +1、10 分钟增量 10、
规则是 `> 10`）与 `YichenLockTimeouts`（单个 zone 每分钟 +1、增量 10、阈值 `vector(20)`）各补一条
`exp_alerts: []` 断言，`promtool test rules` 实跑通过。

## 现状盘点（首跑实测）

| 项 | 实测 | 判定 |
|---|---|---|
| `@Scheduled` 方法 / 类 | 14 个 / 9 个文件 | R1 一致 |
| task 字面量 | 14 个不同 task，与 14 个方法体一一对应 | R2 一致 |
| 默认三态 | 跑 4 · 不装配 8 · 早退 2（合计 14） | R3 一致 |
| 注解形态 | cron 10 个 + fixedDelay 4 个 = 14 | R4 一致 |
| 定时配置键表 | 20 行、键不重复、全在 yml、覆盖 19 个注解键 + `yichen.billing.zone` | R5 一致 |
| 短 for 规则 | `alerts_test.yml` 15 条（修前文档写 13） | R6 修后一致 |
| 测试头承诺 | 覆盖 15 条（修前写 14）；每条 ≥ 2 个断言且两类齐全（修前 2 条缺「不触发」） | R7 修后一致 |

## 反向验证

变异逐段断言退出码与命中串（`/tmp/m168_rev.py`，十七段全红 + 基线绿 + 复位后绿）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 文档方法数 14 → 15 | exit 1 / R1 |
| V2 | 文档类数 9 → 8 | exit 1 / R1 |
| V3 | 文档 task 名 14 → 13 | exit 1 / R2 |
| V4 | 文档默认在跑 4 → 3 | exit 1 / R3 |
| V5 | 文档被关掉 8 → 7 | exit 1 / R3 |
| V6 | 文档早退 2 → 1 | exit 1 / R3 |
| V7 | 文档 cron 注解 10 → 9 | exit 1 / R4 |
| V8 | 文档 fixedDelay 4 → 3 | exit 1 / R4 |
| V9 | 文档定时配置键 20 → 19 | exit 1 / R5 |
| V10 | 文档短 for 规则 15 → 13 | exit 1 / R6 |
| V11 | 测试头覆盖 15 → 14 | exit 1 / R7 |
| V12 | 测试头断言 2 → 3 | exit 1 / R7 |
| V13 | 删掉 `YichenRateLimitRejected` 的「不触发」断言 | exit 1 / 缺一类断言 |
| V14 | `alerts.yml` 改名一条告警（测试并集对不上） | exit 1 / R6 |
| V15 | 源码新增一个 `@Scheduled` 方法（代码 15、文档仍 14） | exit 1 / R1 |
| V16 | 句式被改写（数字写成中文「四」，命中 0 次） | exit 1 / 命中 0 次 |
| V17 | 测试文件一条 `alertname` 都扫不到（解析退化） | exit 2 / 只解析到 0 个 |

## 关键取舍

- **数字句式只认写死的七句**：每句必须命中恰好一次，0 次与 2 次都判红——泛化到「N 个校验脚本」
  这类散文会撞上大量历史叙述（ADR 0165 / 0209 的教训），只能养白名单。「命中 2 次」是新增文档
  小节引用原文时立刻暴露的（本期写说明时自己踩过一次：表里若引用带数字的原句就会变成 2 次，
  说明文字用占位词写）。
- **三态与 task 正则复用 ADR 0210**：计数不是另写一套推导，`expected_state()` 改了这里自动跟上，
  不会出现「矩阵表说 4 个在跑、文档计数说 3 个」的两套口径。
- **R5 是双向的**：不只看「句子的数 == 表行数」，还要求注解引用的键全在表里、表里的键在 yml
  有定义；表里多出的 `yichen.billing.zone`（业务时区键，不是 `@Scheduled` 占位符）只要 yml 有定义
  就允许。
- **R7 同时守「数量」与「两类断言」**：只查「至少 2 个断言」会被「两条都是会触发」骗过；两类都
  要求才算把「先证不响、再证响」这个头里的承诺落实。
- **不动历史 ADR 里的旧数字**：ADR 0139 / 0140 写的 13 / 14 条是当时的决策记录，属历史叙述，
  本脚本只扫 `docs/operations.md` 与 `alerts_test.yml` 文件头两处「现在时」。

## 已知限制

- 只扫 `docs/operations.md` 与 `alerts_test.yml` 文件头；`alerts_test_long_for.yml` 目前没有数量
  声明，不扫；README / AGENTS / CHANGELOG 里的同类数字（多为里程碑历史叙述）不纳入；
- 断言分类按 `- eval_time:` 块切、靠 `exp_alerts: []` 与 `exp_alerts:` 的字面形态判断，改成流式
  YAML 或别的写法需要扩解析器（届时会因 floor 或 R7 判红提示）；
- R5 只认「清单表」在句子之后的第一张 Markdown 表格；表格列顺序改变（配置键不在第二列）会解析
  不到键而报红；
- 错误文案改了要同步改脚本里的正则与提示（7 个 CLAIM 正则集中在文件头部）；
- 自证下限按当前规模取量（14 方法 / 16 告警 / 15 条短 for / 20 个定时键），规模大幅精简时同步下调。

## 影响

- 新增第 59 个校验脚本 `scripts/check_ops_doc_counts.py`，接进 CI 的 `docs` job（紧随
  `check_dashboard_facts.py`）；
- `docs/operations.md` 新增一节说明脚本判定与本地跑法，并同步脚本总数 58 → 59、docs job 21 → 22、
  序号 25–59；
- `deploy/observability/alerts_test.yml`：文件头两处数字改为 15 / 2 并写明第 16 条在哪，补
  `YichenChannelErrors` 与 `YichenLockTimeouts` 各一条「不触发」断言；
- `docs/operations.md` 的「13 条短 for 规则」改 15；
- `.github/workflows/ci.yml` 登记簿注释 58 → 59；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。