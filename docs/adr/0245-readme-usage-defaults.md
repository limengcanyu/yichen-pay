# ADR 0245：README 使用说明里的配置默认值必须与 application.yml 一致

## 背景

README 的「## 开发」到「## 发布」之间是部署与排障时照抄的操作说明，里面手写着一批配置默认值：

- 数值 `export` 样例：限流每 IP 120 次/分钟、客户端表上限 10000、商户配额 0、请求体
  1048576 字节、退款卡单超时 60 秒、补偿扫描间隔 60000 毫秒；
- `ENV`（默认 N 单位）断言：审计保留 180 天、Webhook 积压告警等待 900 秒 / DEAD 阈值 50；
- 正文「请求体默认限制 1 MiB」与样例注释「默认 1 MiB」两处；
- 措辞默认值：「限流默认关闭」「演示接口 /api/dev/... 默认关闭」与三处默认渠道 `fake`。

这些值与 `application.yml` 是两份独立事实：改 yml 默认值后，README 的导出样例仍让读者照抄旧值，
文案仍宣称旧默认行为，而任何构建与现有守卫都不会失败。ADR 0227 的 `check_docs_env_names.py`
只守 ENV **名字**是否命中 yml 占位符，ADR 0201 的 `check_config_defaults.py` 只守
`docs/operations.md` 的「配置参考」表，ADR 0222 / 0225 只守 `docs/api.md`；README 使用章节里的
默认值文案一直没有守卫（ADR 0212 的 `check_readme_examples.py` 只守演示块同源、curl 端点 /
请求体、端口与 ENV 名）。

## 决策

**在既有第 55 个脚本 `check_readme_examples.py` 扩展 R6，不新增脚本（总数仍 79）。**
只扫描 README 的「## 开发」到「## 发布」之间的使用说明区间；Roadmap 与里程碑段是历史叙述，
不纳入。R6 分四类核对，来源统一取 `application.yml` 的默认值（yml 叶子键与占位符默认值复用
`check_config_defaults.py` 的解析）：

- **数值 `export ENV=N`**：使用区间里每一行 `export YICHEN_*/STRIPE_*=数字` 的值必须等于
  application.yml 该 ENV 占位符的默认值（当前 6 处：限流 120 / 10000 / 0、请求体 1048576、
  退款 60 / 60000）；布尔/字符串样例（如 `YICHEN_DEV_ENDPOINTS_ENABLED=true` 是故意开启）不在此列；
- **`ENV`（默认 N 单位）断言**：反引号 ENV 后同一行出现「默认 N」的声明（当前 3 处：审计保留 180、
  告警等待 900、DEAD 阈值 50）的 N 必须等于 yml 该 ENV 默认值；
- **请求体 MiB 文案**：使用区间里「默认 … N MiB」的每个 N，换算成字节后必须等于
  `yichen.security.max-request-body-bytes` 的 yml 默认值（当前 2 处均为 1 MiB ↔ 1048576 字节）；
- **措辞默认锚点**：布尔措辞「限流默认（开启|关闭）」「演示接口 `/api/dev/...` 默认（开启|关闭）」
  映射为 `true/false` 后等于 `yichen.rate-limit.enabled` / `yichen.dev-endpoints-enabled` 默认值；
  三处默认渠道措辞（「默认使用 `X` 渠道」「默认走 X」「默认 X 渠道」）捕获的 X 必须等于
  `yichen.gateway` 默认值。每个锚点必须恰好命中 1 次，否则视为文档结构漂移；
- **自证下限（ADR 0165）**：数值 export ≥ 6、ENV 默认断言 ≥ 3、MiB 断言 ≥ 2、措辞默认 ≥ 5；
  任一解析低于下限退出码 2，业务不一致退出码 1。

不扫描全文的 Roadmap：那里是历史状态记录，可能出现与本轮现行默认值无关的旧数字；新默认值文案
只约束「读者会照抄的使用说明」。也不把 `docs/security-audit.md` 的历史审计数字并入本轮。

## 首跑实测

扩展后实跑零既有漂移：

```
[OK] README 的演示示例与 quickstart 同源、示例命中契约：
  演示块 15 行与 quickstart 逐行相同；curl 8 条、/api 请求 5 个命中契约
  内联 body 2 处；带路径的 localhost:PORT 8 个 = server.port = 8080
  ENV 名 24 个全部在 application.yml 有占位符
  R6 默认值一致：数值 export 6 处 / ENV 默认断言 3 处 / 请求体 MiB 2 处 / 措辞默认 5 条
```

## 反向验证

`/tmp/m197_rev.py`，21 段检查全部通过（基线 + V1–V16 变异 + V17–V20 正对照 + 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0 `[OK]` |
| V1 | README 的 `YICHEN_RATE_LIMIT_REQUESTS_PER_MINUTE` export 改成 121 | exit 1：`export …=121` 与 yml 120 不一致 |
| V2 | yml `requests-per-minute` 默认值改 121 | exit 1：README export 120 与 yml 121 不一致 |
| V3 | README 审计保留天数文案改 181 天 | exit 1：默认 181 与 yml 180 不一致 |
| V4 | yml `audit.retention.days` 默认值改 181 | exit 1：README 默认 180 与 yml 181 不一致 |
| V5 | README「默认限制 1 MiB」改 2 MiB | exit 1：2 MiB 与 yml 1048576 字节不一致 |
| V6 | yml 请求体默认改 2097152 | exit 1：README 1 MiB 与 yml 2 MiB 不一致 |
| V7 | README「限流默认关闭」改「默认开启」 | exit 1：yichen.rate-limit.enabled 默认值 false 不一致 |
| V8 | yml 限流开关默认改 true | exit 1：README「默认关闭」与 yml true 不一致 |
| V9 | README「默认走 fake」改「默认走 stripe」 | exit 1：默认渠道与 yml fake 不一致 |
| V10 | README 删一处数值 export | exit 2：数值 export 5 < 6 自证下限 |
| V11 | README 删一处 ENV 默认断言 | exit 2：ENV 默认断言 2 < 3 自证下限 |
| V12 | README 删一处 MiB 断言 | exit 2：MiB 断言 1 < 2 自证下限 |
| V13 | README 重复一处默认锚点 | exit 1：锚点恰好 1 次失守，实测 2 次 |
| V14 | yml 请求体默认改成非整数字面量 | exit 1：无法核对请求体默认 MiB |
| V15 | yml 退款补偿间隔默认改 60001 | exit 1：README export 60000 与 yml 不一致 |
| V16 | 脚本删一条措辞锚点 | exit 2：措辞默认 4 < 5 自证下限 |
| V17 | 正对照：README 与 yml 同步把审计保留改成 365 天 | exit 0 `[OK]` |
| V18 | 正对照：README 与 yml 同步把请求体默认改成 2 MiB | exit 0 `[OK]` |
| V19 | 正对照：README 与 yml 同步把默认渠道改成 stripe | exit 0 `[OK]` |
| V20 | 正对照：README 与 yml 同步翻转为限流默认开启 | exit 0 `[OK]` |

解析坑：使用区间必须按**行首标题**匹配（`^## 开发` / `^## 发布`），不能用 `str.find`——
同步文档后 Roadmap 的 M197 条目本身引用了「## 开发」到「## 发布」字样，子串查找会先把正文里
的引述当成章节开头，切出一段不含任何默认值的空区间，整段 R6 假红。

## 关键取舍

- **扩展第 55 个脚本而不是新增第 80 个**：README 解析、`application.yml` 读取、自证下限框架已经
  都在 `check_readme_examples.py` 里，新增脚本只会复制入口与解析；
- **复用 `check_config_defaults.py` 的 yml 解析**：嵌套占位符的「有效默认值」已经有单一实现
  （`yml_leaves()` / `effective_default()` / `placeholders()`），避免再造一套半截 YAML 解析；
- **只守使用章节，不守 Roadmap 历史段**：历史记录不能随现行默认值改动，否则守卫会逼人篡改历史；
- **数值 export 自动扫描，布尔/字符串样例不自动扫**：README 当前所有数值 export 恰好都等于默认值，
  可整类守；`YICHEN_DEV_ENDPOINTS_ENABLED=true` 这类是故意演示开启，默认值本身是 false，逐条
  措辞锚点比把示例值一律当默认值更准确；
- **措辞锚点从文本捕获值而不是写死期望值**：默认渠道或开关默认值真要改时，README 与 yml 同步
  更新即可通过（V17–V20 正对照），不需要再改脚本常量。

## 已知限制

- 只覆盖 README 使用章节与 `application.yml` 的默认值；`docs/security-audit.md` 的历史审计数字、
  `docs/sdk.md` 的 SDK 重试/退避默认值、Stripe 验签 5 分钟容忍窗口不在本轮；
- `NUMERIC_EXPORT` 只认 `export ENV=-?数字` 这一形态；若未来使用非默认数值样例，需要显式改写
  为正文或扩展脚本的豁免策略；
- 文本断言只比较「默认 N」中的数字，不校验其后的单位语义（`_DAYS` / `_SECONDS` 后缀与单位的
  对应关系由人工评审；当前三处均为同名语义）；
- 措辞锚点要求恰好命中 1 次，新增同类默认句时需要同步更新 `BOOL_DEFAULTS` /
  `GATEWAY_DEFAULT_PATTERNS` 与自证下限，否则不会自动纳入守卫。

## 影响

- 修改文件：`scripts/check_readme_examples.py`（R6 + 自证下限 + 输出）、
  `docs/adr/0245-readme-usage-defaults.md`、`docs/adr/index.md`、`docs/operations.md`、
  `AGENTS.md`、`README.md` Roadmap、`CHANGELOG.md`；
- 不新增校验脚本，总数仍 79；不改变运行时行为与契约；CI `docs` job 的既有
  `check_readme_examples.py` 步骤自动执行 R6。
