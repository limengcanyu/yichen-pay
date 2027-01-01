# ADR 0237：e2e 断言条数必须单一来源——脚本实际断言 ↔ README 与运维文档的现行声明

## 背景

`scripts/check_smoke_wiring.py`（ADR 0194）已经静态统计 `scripts/e2e.sh` 的断言数（R6 只要求
`≥ 20`，作为防解析退化的下限），但 `README.md` 与 `docs/operations.md` 里仍各自手抄了这份
条数：

| 位置 | 手抄内容 | 不跟着改的后果 |
|---|---|---|
| `README.md` 端到端验收 | 「脚本依赖 `curl` 与 `jq`，共 29 项检查」 | 新增 / 删除一条 `expect_code` / `expect_jq` 后文档仍写旧数；使用者对不上「跑完应该看到多少项」，也看不出脚本是否被截断 |
| `docs/operations.md` 镜像冒烟 | 「再以 `BASE_URL` 指向该端口跑一遍 `scripts/e2e.sh`（29 项断言）」 | 同一份断言数出现第二份手抄；CI 冒烟跑的是脚本，文档承诺的是旧数 |

`check_smoke_wiring.py` 只把断言数当下限（`MIN_E2E_ASSERTS = 20`），**不比对文档**；把文档里的
数字改大或改小、重复写一句、删掉整句，都不会让任何构建失败。它是 ADR 0165 同族的「数字第二事实」，
也是 ADR 0194 已知限制之外的漏口。

盘点现行文档时还发现既有漂移：`README.md` 与 `docs/operations.md` 都写 **30 项**，而
`scripts/e2e.sh` 按 `check_smoke_wiring.py` 的同一套统计（`^\s*(?:expect_code|expect_jq)\s`）
实际是 **29 处**——其中一条 `expect_jq` 在 `if` 分支里带缩进，手工按行首 grep 会漏掉它。历史
里程碑（README Roadmap 的 M146 条目、AGENTS 的验收记录）里的旧数字属于当时事实，不追改。

## 决策

不新增脚本，扩展第 37 个脚本 `scripts/check_smoke_wiring.py` 加 **R7**，复用已有的
`count_asserts()` 作为唯一实际条数来源：

- **R7 文档条数**：`README.md` 的「脚本依赖 `curl` 与 `jq`，共 N 项检查：」与
  `docs/operations.md` 的「跑一遍 `scripts/e2e.sh`（N 项断言）」各恰好命中 1 次，且 N 等于
  e2e 实际断言数。命中 0 次（措辞改了 / 锚点缺失）、≥ 2 次（复制了一份）、文件缺失、数字不等
  都 `exit 1`；
- **空白宽容**：两处锚点的数字前后允许任意空白（`共29项检查` / `（29项断言）` 与带空格写法等价），
  避免因排版调整假红；
- **自证下限**：R7 统计锚点命中数，少于 2 处直接报问题；同时沿用 R6 的 `e2e 断言数 ≥ 20` 与
  `count_asserts()` 对缩进行的捕获，解析退化时不允许报 OK；
- 同步把两处现行文档从错误的 `30` 改正为 `29`；脚本 docstring 去掉会过期的具体数字并登记 R7，
  `docs/operations.md` 镜像冒烟一节补 R7 说明。

## 首跑实测

改之前运行扩展后的脚本，命中两处既有漂移：

```
[FAIL] CI 与冒烟脚本对不上，共 2 处：
  - R7 `README.md 端到端验收` 写 30 项断言，`scripts/e2e.sh` 实际 29 处
  - R7 `docs/operations.md 镜像冒烟` 写 30 项断言，`scripts/e2e.sh` 实际 29 处
```

把两处文档改为 `29` 后输出：

```
[OK] `docker` job 在构建镜像之后第 6 步调用 `scripts/smoke.sh`：1 处 e2e 调用传了 BASE_URL 且不吞退出码，退出码经 `exit "$e2e_rc"` 透传；无 continue-on-error，清理按 3 个精确名且有 trap EXIT，无全机级 docker 过滤；e2e 29 处断言 ≥ 20，README 与 docs/operations.md 的 29 项声明一致（2 处锚点）
```

## 反向验证

`/tmp/m189_rev.py`，17 段检查全部通过（基线 1 段 + V1–V12 + P1–P2 正对照 2 段 + T1 下限 1 段 +
复位 1 段）：

| # | 变异 | 期望 |
|---|---|---|
| V1 / V4 | README / operations 写 `30`，实际 `29` | exit 1 |
| V2 / V5 | README / operations 锚点删掉 | exit 1 |
| V3 / V6 | README / operations 锚点重复一份 | exit 1 |
| V7 | e2e 新增一条顶层断言（29→30），文档仍 29 | exit 1 |
| V8 | 删掉 e2e 里缩进的那条 `expect_jq`（29→28），验证缩进行不被漏计 | exit 1 |
| V9 | e2e 新增一条缩进断言（29→30），文档仍 29 | exit 1 |
| V10 | e2e 断言删到 18 条（低于 `MIN_E2E_ASSERTS=20`） | exit 1 |
| V11 / V12 | 删除 `README.md` / `docs/operations.md` | exit 1 |
| P1 | 正对照：e2e +2→31，README / operations 同步 31 | exit 0 |
| P2 | 正对照：文档写成 `共29项检查` / `（29项断言）` 空白宽容 | exit 0 |
| T1 | `MIN_E2E_ASSERTS` 抬到 999 | exit 1 |

## 关键取舍

- **扩展 `check_smoke_wiring.py` 而不新增第 78 个脚本**：断言数统计函数与「CI 冒烟真的跑 e2e」
  同属一条链，复用同一解析器可避免出现第二套统计口径（例如一份漏缩进行、一份不漏）；本轮只是
  给既有的 R6 计数补一个「文档也必须说同一个数」的比对维度；
- **只锚定现行文档的两句，不追改历史记录**：`README.md` Roadmap 的 M146 条目、`AGENTS.md` 验收
  记录与 `docs/security-audit.md` 的旧数字属于当时事实，强行统一会把史实改错；守卫只认当前用法
  段落的两处精确锚点；
- **不把 `README.md` 里「脚本依赖…共 N 项检查」改成更宽松的「N 项左右」**：断言数就是使用者跑完
  脚本会看到的计数（`端到端验收通过：$PASS 项`），必须精确对齐；空白宽容只是避免排版差异造成
  假红；
- **失败一律 exit 1**：与 `check_smoke_wiring.py` 既有六段的返回码约定保持一致（R7 锚点缺失与
  数字不等均为不一致，不是新增解析器退化），解析退化的防假绿由 R6 下限承担。

## 已知限制

- 只核对 `README.md` 端到端验收与 `docs/operations.md` 镜像冒烟两处现行锚点；其他文档
  （ADR / CHANGELOG / 安全审计 / AGENTS 历史记录）里的断言数不在范围内；
- 只统计字面量形式的 `expect_code` / `expect_jq` 调用；若以后把断言封装进辅助函数或循环生成，
  `count_asserts()` 会少算，R6 的 `≥ 20` 只能拦住明显退化，届时要同步升级统计方式；
- 不执行 `scripts/e2e.sh`，只做静态计数与文档比对；断言本身是否通过仍需 `smoke.sh` 与真实运行
  验证；
- 文档锚点措辞改动（例如把「共 N 项检查」换成「N 项检查」）会触发命中 0 次红灯，需要同步更新
  `CLAIM_README` / `CLAIM_OPS` 正则与本节说明。
