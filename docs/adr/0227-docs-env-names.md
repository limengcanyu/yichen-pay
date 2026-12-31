# ADR 0227：用户文档里的环境变量名必须命中 `application.yml` 占位符

## 背景

`README.md`、`docs/*.md` 里写着的 `YICHEN_*` / `STRIPE_*` 环境变量名，是部署与排障时照抄的名字。
Spring Boot 对「名字拼错、yml 里没有这个占位符」的环境变量既不报错也不告警，只当它不存在、继续用
默认值：

- 文档写 `YICHEN_WEBHOOK_ENABLE=true`（少一个 D），运维照抄导出，Webhook 仍是关的；
- 文档写 `STRIPE_SECRET_KEYY`，Stripe 渠道永远不可用；
- yml 把某个占位符改名，文档里的旧名不会让任何构建失败；
- 文档写 `YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE` 多一个 S，商户配额仍是 0。

ADR 0182 守 e2e 端点、0211 守 quickstart 示例与配置表、0212 守 README 示例，各只覆盖一处；
`docs/operations.md`、`docs/api.md`、`docs/sdk.md`、`docs/security-audit.md` 里的 ENV 名没有守卫。

## 决策

新增第 70 个校验脚本 `scripts/check_docs_env_names.py`（纯标准库，只读）：

- **R1 文档 → yml**：扫描 `README.md` 与 `docs/*.md`（`docs/adr/`、`CHANGELOG.md` 是历史记录不纳入），
  每个 `YICHEN_*` / `STRIPE_*` token 必须是 `application.yml` 里 `${ENV:...}` 的占位符名；未命中的
  报出 `文件:行号` 并退出码 1；
- **R2 反例豁免**：`YICHEN_API_KYE` 是 `docs/operations.md` 说明「compose 拼错时静默关鉴权」的故意
  反例，只允许恰好出现 1 次；出现 ≥ 2 次（别处也拼错）或 0 次（反例句被删）都报红，若它真进了
  `application.yml` 则报豁免陈旧；
- **R3 自证下限（ADR 0165）**：含 ENV 的文档 ≥ 5、出现次数 ≥ 80、唯一名 ≥ 30、yml 占位符 ≥ 60；
  解析退化 / 缺失文件 / 低于下限退出码 2，名称不一致或反例豁免次数不对退出码 1。

不新增环境变量词表：已知名直接从 `application.yml` 的占位符解析，yml 改名时文档不跟就会红。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| 含 ENV 的用户文档 | 6 个（README + docs/api、operations、quickstart、sdk、security-audit） |
| ENV 出现次数 | 104 处 |
| 唯一名 | 35 个（34 个有效 + 1 个反例豁免 `YICHEN_API_KYE`） |
| `application.yml` 占位符 | 92 个 |
| 既有漂移 | 0 处 |

## 反向验证

`/tmp/m179_rev.py`，14 段变异 + 基线绿 + 复位后绿（14/14）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | `docs/api.md` 写未知 `YICHEN_BOGUS_ENV` | exit 1 |
| V2 | `docs/operations.md` 把 `YICHEN_WEBHOOK_ENABLED` 拼成 `..._ENABLE` | exit 1 |
| V3 | README 再写一次 `YICHEN_API_KYE` | exit 1 |
| V4 | 删掉 `operations.md` 的故意反例句 | exit 1 |
| V5 | yml 把 `YICHEN_DEV_ENDPOINTS_ENABLED` 改名 | exit 1 |
| V6 | `docs/sdk.md` 写 `STRIPE_SECRET_KEYY` | exit 1 |
| V7 | 把 `YICHEN_API_KYE` 加进 yml 占位符 | exit 1 |
| V8 | 文档与 yml 全量同步换成新名字（正对照） | exit 0 |
| V9 | `MIN_FILES` 抬高 | exit 2 |
| V10 | `MIN_OCCURRENCES` 抬高 | exit 2 |
| V11 | `MIN_UNIQUE` 抬高 | exit 2 |
| V12 | `MIN_KNOWN` 抬高 | exit 2 |
| V13 | yml 清空成无占位符 | exit 2 |
| V14 | README 缺失 | exit 2 |

## 关键取舍

- **扫全部使用者文档，不只补 `docs/operations.md`**：`docs/api.md`、`docs/sdk.md`、
  `docs/security-audit.md` 同样在部署/排障时被照抄，扫一份文件清单就能覆盖以后新增的 `docs/*.md`；
- **不扫 `docs/adr/` 与 `CHANGELOG.md`**：历史记录里的旧名字（含改名前的 ENV 与故意反例）不应被
  要求跟上今天，纳入只会逼人改历史；
- **反例豁免显式计数**：`YICHEN_API_KYE` 在一句教学反例里是必要的，但豁免不能变成「任何文档都能写
  这个错名」，所以要求恰好出现 1 次；进入 yml 后也必须删除豁免；
- **不校验 yml 里的每个占位符都被文档提到**：92 个占位符里大量是内部开关与密钥，不需要全部写进
  面向用户的文档；
- **不检查环境变量值**：只守名字，值交给配置参考表（ADR 0201）、quickstart 配置表（ADR 0211）与
  README 示例（ADR 0212）。

## 已知限制

- 只认大写 `YICHEN_*` / `STRIPE_*` 形态的 token；`YICHEN_…` 这类省略写法、英文散文里的小写变量名
  不匹配也不误报；
- 只检查文档与 yml 占位符，不验证 compose、CI 或实际部署是否真的设置了这个环境变量（compose
  变量由 ADR 0145 / 0146 守）；
- 反例豁免是硬编码在脚本里的单条登记，新增教学反例时需要同步加豁免与反例计数断言；
- 不检查文档里的环境变量值是否与 yml 默认值一致（值的一致性由 ADR 0201 / 0211 / 0212 的配置表
  覆盖，散文里的 `=true` 示例不是配置表）。

## 影响

- 新增第 70 个脚本 `scripts/check_docs_env_names.py`，接进 CI 的 `docs` job（紧随
  `check_readme_examples.py`）；
- `docs/operations.md` 新增本节说明并同步脚本总数 69 → 70、分布 `docs` 33 + `console` 37、
  序号 26–70；ci.yml 注释 69 → 70；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。
