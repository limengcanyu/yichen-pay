# ADR 0244：文档站首页的模块表必须与 README 同源并与 Maven 依赖一致

## 背景

ADR 0220 的 `scripts/check_module_dependencies.py` 把 README「## 模块」表的依赖列与根
`pom.xml`、各模块 `pom.xml` 的直接依赖对齐，并在首跑修正了 README 里 `yichen-pay-app`
漏写 `ledger` 与 `adapter-stripe` 的漂移。

但文档站首页 `docs/index.md` 里还有一张结构相同的「## 模块」表（模块 / 职责 / 依赖）。
M172 只改了 README，这份拷贝没有同步：`docs/index.md` 的 `yichen-pay-app` 行仍写「依赖 core」，
而实际 `pom.xml` 直接依赖 core、ledger、adapter-stripe。两张表还各自手抄一份「职责」列，
任何一边改动职责或依赖都不会让 CI 失败，文档站首页（新用户第一页）却把人带向错误的依赖图。

## 决策

**在既有第 63 个脚本 `check_module_dependencies.py` 扩展判定，不新增脚本。** 将原本只读
`README.md` 的模块表解析推广为同时读取 `README.md` 与 `docs/index.md` 的「## 模块」表：

- **R1 模块集合**：根 `pom.xml` `<modules>` 与两张表的第一列分别双向一致，每个模块在每张表里
  恰好一行；
- **R2 依赖声明**：两张表「依赖」列每个 token 仍必须是已知模块（全名或去 `yichen-pay-` 前缀
  简称），且该模块 `pom.xml` 确有这条非 test 的 `io.github.rock` 直接依赖；
- **R3 反向覆盖**：每个模块 `pom.xml` 的每条内依赖必须出现在两张表各自该行「依赖」列；
- **R4 职责一致**：两张表同一模块的「职责」列不能为空且必须逐字一致（同一份第二事实的两份拷贝）；
- **R5 自证下限（ADR 0165）**：reactor 模块 ≥ 5、两张表各 ≥ 5 行、内依赖边 ≥ 4、职责配对 ≥ 5；
  缺文件 / 根 pom 或任一表解析为空 / 低于下限退出码 2，业务不一致退出码 1；
- 同步修正 `docs/index.md` 的 `yichen-pay-app` 依赖为 `core、ledger、adapter-stripe`，脚本总数
  仍 79。

**1. 为什么两张表都各自与 POM 比对，而不是只要求两表相同。** 两张表可能同时写错（例如都漏了
新模块依赖），仅做两表互比会一起漏过；分别与 Maven 事实双向比对，才能既保证单表正确，又天然
保证两表依赖一致。

**2. 为什么把「职责」列也纳入（R4）。** 职责和依赖一样是重复事实：目前两份逐字相同，只改一边
时构建与原有脚本都全绿，两张文档会长期说法不一。要求逐字一致迫使改职责时同步修改两处；若未来
希望两份职责表述不同，应显式设计不同字段或从单一源生成，而不是让其中一份默默过期。

**3. 为什么不扫描全部 Markdown。** 其它文档（ADR 历史、变更日志）会叙述模块关系，但不是现行
模块表；只对有固定「## 模块」结构的 README 与文档站首页做表级校验，避免把叙述性文字当作第二
事实。

**4. 文档与索引同步。** 新增 ADR 0244 与索引行；`docs/operations.md` 的 ADR 0220 章节更新为
ADR 0220 / ADR 0244，补 R4 职责一致、R5 下限与首跑漂移；`AGENTS.md` 里程碑表与进度 bullet、
README Roadmap、CHANGELOG `Unreleased` 各加 M196 一条。

## 首跑实测

扩展脚本后先跑修正前的仓库，退出码 1，准确抓到 `docs/index.md` 的两处沿袭漂移：

```
[FAIL] 模块表与 Maven 模块实际依赖有 2 处不一致：
  - R3 模块 `yichen-pay-app` 的 pom.xml 直接依赖 `yichen-pay-adapter-stripe`，docs/index.md 该行「依赖」列没有写出来
  - R3 模块 `yichen-pay-app` 的 pom.xml 直接依赖 `yichen-pay-ledger`，docs/index.md 该行「依赖」列没有写出来
```

修正 `docs/index.md` 后：

```
[OK] README 与 docs/index.md 模块表均与 Maven 模块实际依赖一致：5 个模块 / README 5 行 / docs/index.md 5 行；内依赖边 5 条（表内声明 README.md 5 / docs/index.md 5 条） / 职责一致 5 条
```

## 反向验证

`/tmp/m196_rev.py`，20 段检查全部通过（V0 基线 + V1–V16 变异 + V17–V18 正对照 + V19 复位后基线）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0 `[OK]` |
| V1 | `docs/index.md` 的 app 依赖退回只写 `core` | exit 1：R3 缺 `yichen-pay-ledger` / `yichen-pay-adapter-stripe` |
| V2 | `docs/index.md` 的 app 多写 `sdk` | exit 1：R2 声明了 pom 里没有的直接依赖 |
| V3 | `docs/index.md` 缺 sdk 行 | exit 1：R1 根 pom 模块未出现在该表 |
| V4 | `docs/index.md` 多出未知模块行 | exit 1：R1 不在根 pom `<modules>` 中 |
| V5 | `docs/index.md` 重复 app 行 | exit 1：R1 出现 2 行，应恰好一行 |
| V6 | README 的 app 依赖漏 `ledger` | exit 1：R3 反向覆盖缺 ledger |
| V7 | 只改 `docs/index.md` 的 app 职责 | exit 1：R4 两份职责不一致 |
| V8 | 只改 README 的 ledger 职责 | exit 1：R4 两份职责不一致 |
| V9 | `docs/index.md` 的 sdk 职责为空 | exit 1：R4 职责列为空 |
| V10 | `docs/index.md` 的「## 模块」标题改名 | exit 2：缺少「## 模块」小节 |
| V11 | 删除 `docs/index.md` | exit 2：缺少文件 |
| V12 | README 的「## 模块」标题改名 | exit 2：缺少「## 模块」小节 |
| V13 | `docs/index.md` 依赖 token 写成 `unknown` | exit 1：R2 不是已知模块 |
| V14 | sdk 的 pom 新增一条内依赖而两表都未写 | exit 1：R3 同时在 README 与 docs/index.md 报缺 |
| V15 | `MIN_MODULES` 抬到 99 | exit 2：自证下限失败 |
| V16 | `MIN_RESPONSIBILITIES` 抬到 6 | exit 2：职责配对 5 低于下限 6 |
| V17 | 正对照：`docs/index.md` 使用模块全名依赖 | exit 0 `[OK]` |
| V18 | 正对照：两表同步改 sdk 职责 | exit 0 `[OK]` |
| V19 | 全部还原 | exit 0 `[OK]` |

## 关键取舍

- **复用第 63 个脚本而不是新增第 80 个**：模块集合、POM 内依赖解析、简称归一化已经在该脚本里，
  新增独立脚本会复制解析器并可能与既有守卫漂移；
- **两表各自核对依赖 + R4 职责互比**：既防两张表同时写错，也防改职责只改一边；
- **依赖 token 仍兼容简称与全名**：V17 正对照验证全名写法同样通过，文档常用简称不必强制改写；
- **严格解析失败退出码 2**：缺文件、缺小节或表为空都按解析退化处理，避免「一处都没扫到」被当成
  一致（同 ADR 0165）。

## 已知限制

- 只覆盖 README 与 `docs/index.md` 的「## 模块」表；若未来新增第三份模块表（如单独架构文档），
  需要扩展脚本或从单一源生成，否则新表会脱离守卫；
- R4 要求两份职责逐字一致，若未来希望两处采用不同表述（如首页更短），需先设计字段分工再调整
  守卫，当前口径是同一份事实的两份拷贝；
- 只核对依赖与职责列，不核对该表叙述之外的架构图（README「## 架构」文本）与模块数量说明；
- 只统计非 test 的 `io.github.rock` 直接依赖，传递依赖与第三方依赖不在表内，也不在守卫范围。
