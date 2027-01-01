# ADR 0250：现行文档点名的验证测试类必须真实存在

## 背景

`docs/security-audit.md` 用「验证：`ConsoleSessionSecurityIntegrationTest` 断言…」证明修复有效，
`docs/operations.md` 用「运行时证据是 `ConsoleWriteScopeIntegrationTest` 三例」兜底写入口的商户
归属，`docs/api.md` 与 `CONTRIBUTING.md` 用 `OpenApiContractTest` 说明契约与控制器映射双向校验，
`docs/code-style.md` 用 `ArchitectureTest` 说明 CI 门禁。这些反引号里的 Java 测试类名是文档对
「这件事有测试守着」的承诺。

测试类随重构改名、拆分或删除后，文档仍指向旧名字，而 `mkdocs build --strict`、静态守卫与构建
不会校验这些名字：读文档的人找不到那个类，无法从名字回溯真正的覆盖点，评审时还把「已经验证」
当成当前事实。本轮实测：现行文档共 12 篇（README 剔除 Roadmap 后）引用 16 处 / 11 个唯一测试类，
全部命中 `src/test/java` 下 170 个测试类；另一方面历史叙述里确有陈旧名字（`AGENTS.md` 的
`SettlementDiffAdvisoryIntegrationTest`、ADR 0038 / 0116 / 0203 的旧名），说明改名不带改文档是
会真实发生的漂移，只是历史快照不应逼着后人回改。

## 决策

**新增第 80 个脚本 `scripts/check_doc_test_refs.py`，CI 的 docs job 里运行（总数 79 → 80、
docs job 38 → 39）。**

- **范围只含现行文档**：`README.md`（剔除 `## Roadmap` 到下一个 `## ` 之间的历史路线图）、
  `CONTRIBUTING.md`、`SECURITY.md` 与 `docs/*.md`；`docs/adr/**`、`AGENTS.md`、`CHANGELOG.md`
  是历史叙述，不纳入。README 的 Roadmap 是历史验收条目，测试改名同样不追改。
- **R1 引用存在**：用反引号包住的 Java 测试类名（首字母大写，以 `Test` 结尾或以小写字母加 `IT`
  结尾，如 `OpenApiContractTest` / `FooIT`）必须能在任意 Maven 模块的
  `*/src/test/java/**/*.java` 中找到同名文件。`CREDIT` / `DEBIT` / `LIMIT` 这类全大写常量、
  没有反引号的纯文本与 `ghostTest` 不命中。
- **R2 扫描自证**：扫到的测试类文件数 ≥ 100（当前 170）；测试根路径写错或模块布局变化导致扫到
  0 个类时退出码 2，而不是把缺失误报成引用问题。
- **R3 自证下限（ADR 0165）**：扫描文档 ≥ 6 篇（当前 12）、引用 ≥ 8 处（当前 14）、唯一测试类
  ≥ 8 个（当前 11）。任一低于下限、文件读取失败或解析退化到 0 时退出码 2；引用缺失退出码 1。
- **重复引用不算错**：同一测试类在多篇文档反复点名是正常的（`OpenApiContractTest` 在
  `docs/api.md` 与 `CONTRIBUTING.md` 各出现一次）。

`check_script_registry.py` 同步登记：脚本 docstring 首个 ADR 引用指向本文、CI 只调用一次、
「第 80 个脚本」序号与总数相等。

## 首跑实测

扩展后实跑零既有漂移：

```
[OK] 现行文档里引用的验证测试类全部存在：扫描 12 篇（README 不含 Roadmap）/ 引用 16 处 / 11 个唯一测试类；
     全部命中 src/test 同名 .java，测试类 170 个（ADR 0250）
```

共核对 12 篇现行文档、16 处引用 / 11 个唯一测试类，全部在 170 个测试类中命中。

## 反向验证

`/tmp/m202_rev.py`，14 段检查全部通过（基线 + V1–V4 缺失 + D1 重复 + P1–P5 忽略 + T1–T2 解析退化 + 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0：`引用 16 处 / 11 个唯一测试类` |
| V1 | 把被引用的 `ChannelSelectionTest.java` 改名 | exit 1：报 `ChannelSelectionTest` 缺失 |
| V2 | `docs/security-audit.md` 追加不存在测试类 `GhostIntegrationTest` | exit 1：报缺失 |
| V3 | `docs/api.md` 追加不存在 `GhostIT` | exit 1：报缺失（覆盖 `IT` 后缀） |
| V4 | 把 `docs/operations.md` 引用的 `ConsoleWriteScopeIntegrationTest.java` 改名 | exit 1：报缺失 |
| D1 | `docs/security-audit.md` 再点名一次存在的 `ChannelSelectionTest` | exit 0：重复引用通过 |
| P1 | `README.md` 的 `## Roadmap` 内追加不存在的 `RoadmapGhostTest` | exit 0：历史路线图不扫描 |
| P2 | ADR 0248 追加不存在的 `AdrGhostTest` | exit 0：ADR 历史快照不扫描 |
| P3 | `docs/security-audit.md` 追加 `` `CREDIT` `DEBIT` `LIMIT` `` | exit 0：全大写常量不误判为 `IT` |
| P4 | `docs/security-audit.md` 追加无反引号的 `PlainGhostTest` | exit 0：只认反引号引用 |
| P5 | 追加 `ghostTest` 与 `Ghost`（非测试类后缀） | exit 0：不命中测试类模式 |
| T1 | 清空所有现行文档（0 处引用） | exit 2：低于引用下限，不许空真 |
| T2 | 把 `MIN_TEST_CLASSES` 抬到 1000 | exit 2：扫描退化按解析失效处理 |
| V5 | 复位后基线 | exit 0：16 处 / 11 个唯一测试类 |

## 关键取舍

- **只扫现行文档，不扫 ADR / AGENTS / CHANGELOG / README Roadmap 历史**：历史快照里已有 4 个
  陈旧测试名，它们是当时的记录而非现行承诺；如果纳入就得为了历史描述回改快照，违反「旧历史
  叙述不追改」。现行文档（安全审计、运维、API、贡献指南、代码规范）才是读者按图索骥的依据。
- **按文件名存在性判定，不解析 JUnit 注解或类内方法**：文档点名的粒度是类，判断「类还在」即可
  抓改名 / 删除 / 拆分；方法级验证由测试本身与 CI 保证，不在静态文档守卫里重复实现。
- **正则要求首字母大写且后缀严格**：`CREDIT` / `DEBIT` / `LIMIT` 以 `IT` 结尾但不是测试类，
  `[a-z]IT` 要求 `IT` 前一个字符是小写字母，`GhostIT` 命中而 `LIMIT` 不命中；同时只认反引号
  包裹，避免正文里顺带提到的标识符误报。
- **只扫 `*/src/test/java`**：测试类只应在测试源码树里；主代码树 `src/main/java` 里的同名类不会
  被当成测试证据。
- **不新增白名单**：若将来出现无法解析的测试类名，先按实际测试类修正文档或补新的后缀模式，
  不静默豁免。

## 已知限制

- 只判断同名 `.java` 文件存在，不校验类内的测试方法数量、`@Test` 注解或是否真的被 Maven 执行；
  「文档写三例、测试实际只剩两例」这类数量漂移不在本期范围。
- 不解析非 Java 测试（目前仓库无 Kotlin / Groovy 测试）；若将来引入其他测试语言需要扩扫描根与
  后缀。
- 仅扫描反引号包住的类名；不加反引号的正文提及不在守卫范围（按约定，文档引用测试类统一加
  反引号）。
- 历史文档（ADR、AGENTS、CHANGELOG、README Roadmap）中的陈旧测试名保留不改，作为历史记录。

## 影响

- 新增 `scripts/check_doc_test_refs.py`（第 80 个校验脚本，`docs` job）。
- `.github/workflows/ci.yml`：docs job 在脚本登记簿之前新增该守卫步骤，并把「N 个校验脚本」
  注释更新为 80。
- `docs/operations.md`：新增本节说明，同步脚本总数 80、`docs` job 39 + `console` job 41、序号
  26–80、登记簿输出引用。
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md`：登记 M202 / ADR 0250。
