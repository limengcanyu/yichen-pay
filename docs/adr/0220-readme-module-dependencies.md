# ADR 0220：README 的模块依赖表必须与 Maven 模块实际依赖一致

## 背景

README「## 模块」表列着 5 个模块及各自「依赖」列，是新人理解「谁依赖谁」的第一张图：

| 模块 | 职责 | 依赖 |
|---|---|---|
| `yichen-pay-core` | 领域模型、状态机、端口定义，无框架依赖 | 无 |
| `yichen-pay-ledger` | 复式记账模型 | core |
| `yichen-pay-app` | 应用服务（用例编排） | core |
| `yichen-pay-adapter-stripe` | Stripe 渠道适配器 | core |
| `yichen-pay-sdk` | Java 客户端与 Webhook 验签工具 | 无 |

这张表与根 `pom.xml` 的 `<modules>`、各模块 `pom.xml` 的内依赖是两份独立事实。
依赖变了表不跟着变，构建照常通过——`ArchitectureTest` 守的是代码分层，不读 README；
Maven 自己也不会因为文档写错依赖报错。结果就是新人按旧图评估改动影响面。

**首跑抓到 2 处既有漂移**：`yichen-pay-app` 的 `pom.xml` 直接依赖 `yichen-pay-core`、
`yichen-pay-ledger`、`yichen-pay-adapter-stripe`，README 的「依赖」列只写了 `core`，
漏了 `ledger` 与 `adapter-stripe`。

## 决策

新增第 63 个校验脚本 `scripts/check_module_dependencies.py`（纯标准库），四段：

- **R1 模块集合**：根 `pom.xml` 的 `<modules>` 与 README「## 模块」表第一列的模块集合
  双向一致；每个模块恰好一行（表内重复行或表里有根 pom 没有的模块都判红）；
- **R2 依赖声明**：表里「依赖」列的每个 token 必须是已知模块（全名 `yichen-pay-xxx`
  或去掉 `yichen-pay-` 前缀的简称 `xxx` 都认），且该模块 `pom.xml` 确实直接依赖它；
  只统计 `groupId=io.github.rock` 且非 `test` scope 的内依赖——test 依赖是测试脚手架，
  不属于模块架构依赖；
- **R3 反向覆盖**：每个模块 `pom.xml` 的每条内依赖都必须在 README 该行「依赖」列里出现；
- **R4 自证下限（ADR 0165）**：reactor 模块 ≥ 5、README 表行 ≥ 5、内依赖边 ≥ 4；
  根 pom 或表解析为空直接退出码 2（不能把读空当成一致），模块 `pom.xml` 缺失或依赖指向
  reactor 之外的内模块也退出码 2；业务不一致退出码 1；全部一致但数量低于下限退出码 2。
  业务不一致优先于下限（否则「改错一行」会被吞成解析退化）。

**同轮修法**：README `yichen-pay-app` 行的依赖改成 `core、ledger、adapter-stripe`。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| reactor 模块 / README 表行 | 5 / 5 |
| 实际内依赖边 | 5（ledger→core、app→core / ledger / adapter-stripe、adapter-stripe→core） |
| 表内声明边（修法后） | 5 |
| 首跑不一致 | 2 处：README app 行漏 `ledger` 与 `adapter-stripe` |

## 反向验证

变异逐段断言退出码与命中串（`/tmp/m172_rev.py`，十五段全红/全绿 + 基线绿 + 复位后绿）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | README app 依赖改回只有 `core` | exit 1 / R3 |
| V2 | README app 依赖多加 `sdk` | exit 1 / R2 |
| V3 | README ledger 依赖改成 `无` | exit 1 / R3 |
| V4 | README adapter-stripe 依赖多加 `ledger` | exit 1 / R2 |
| V5 | README app 依赖加未知 token `foo` | exit 1 / R2 |
| V6 | README 复制一份 app 行（重复行） | exit 1 / R1 |
| V7 | README 删掉 `yichen-pay-sdk` 行 | exit 1 / R1 |
| V8 | README 多加幽灵模块行 | exit 1 / R1 |
| V9 | 根 pom 删掉 `yichen-pay-sdk` 模块 | exit 1 / R1 |
| V10 | ledger pom 多加 `adapter-stripe` 依赖 | exit 1 / R3 |
| V11 | adapter-stripe pom 删掉 `core` 依赖 | exit 1 / R2 |
| V12 | app pom 加一条 `test` scope 的 `sdk` 内依赖（正对照） | exit 0 |
| V13 | 根 pom 删掉整个 `<modules>` 块 | exit 2 |
| V14 | README 模块表删掉全部行 | exit 2 |
| V15 | 删掉 `adapter-stripe/pom.xml` | exit 2 |

## 关键取舍

- **依赖列用简称**：现有表风格写 `core` 而不是 `yichen-pay-core`，脚本同时认全名与
  `yichen-pay-` 前缀简称；未知 token 直接判红，避免表里出现解释性文字被悄悄忽略。
- **只算非 test 的内依赖**：test scope 依赖不改变模块架构边界；保留 V12 正对照，
  证明给 app 加一个 test 内依赖不会逼 README 跟着改。
- **业务不一致优先于下限**：先收集 R1–R3 的具体差异并返回 exit 1，只有全绿但条目数量
  异常小（如解析器退化漏扫）才用自证下限退回 exit 2（ADR 0165 的判据）。
- **只看直系依赖**：与 Maven `pom.xml` 的 `<dependencies>` 对齐，不展开传递依赖；
  README 表表达的是直接依赖关系。

## 已知限制

- 不校验「职责」列文案与模块实际内容是否描述准确；
- 不校验 `<dependencyManagement>` 或 optional 语义，当前模块没有内部可选依赖；
- 只解析根 pom `<modules>` 的聚合模块，若未来引入子聚合或 profile 动态模块需要扩展解析；
- 只识别 `io.github.rock` 这一组内的模块依赖，外部第三方依赖不在表内表达。

## 影响

- 新增第 63 个校验脚本 `scripts/check_module_dependencies.py`，接进 CI 的 `docs` job（紧随
  `check_toolchain_versions.py`）；
- 修正 README `yichen-pay-app` 依赖列为 `core、ledger、adapter-stripe`；
- `docs/operations.md` 新增本节说明；脚本总数 62 → 63，登记簿分布 `docs` 27 + `console` 36、
  序号 26–63；
- `.github/workflows/ci.yml` 登记簿注释 62 → 63，新增「校验 README 模块依赖表与 Maven 模块一致」步骤；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。