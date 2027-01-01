# ADR 0229：契约 schema 的默认值必须满足自身声明的约束

## 背景

`docs/openapi.yaml` 里一共 48 处 `default:`：41 处 GET query 参数默认值、7 处请求体字段
默认值。每个 `default` 紧挨着同一个 schema 上的 `type` / `minimum` / `maximum` / `enum`，
但它们是两份可以互相矛盾的声明，此前没有任何守卫比对：

- `default: 0` 同时 `minimum: 1`：契约承诺「不传时为 0」，可调用方真的传 0 会被显式拒绝
  （ADR 0189 / 0192），客户端按文档省略字段拿到的不是文档说的结果；
- `default: 200` 同时 `maximum: 100`：默认值本身落在非法区间，SDK 或网关按 `default` 预填
  请求时必然被拒；
- `default: DAY` 但 `enum: [MONTH]`：文档写着一个枚举之外的默认值；
- `default: "20"` 而 `type: integer`：类型不符，生成的客户端模型会把默认值解析成错类型；
- `minimum > maximum`：区间自己倒置，默认值无论取什么都会踩到其中一条。

M178 的 `check_query_param_defaults.py` 只比契约 `schema.default` 与后端
`@RequestParam(defaultValue)`，并在已知限制里明确「不校验默认值落在 minimum/maximum 区间」；
M141 / M144 的区间守卫只看约束有没有被后端显式拒绝，同样不看 `default` 本身。本脚本把
「默认值 vs 自身约束」这一维补齐。

## 决策

新增第 72 个校验脚本 `scripts/check_contract_defaults.py`（纯标准库 + PyYAML，只读），
递归遍历整份 `docs/openapi.yaml`，收集每个带 `default` 的 schema 节点：

- **R1 类型合法**：每处 `default` 必须符合同一 schema 的 `type`（整数不接受 bool、number
  接受 int/float、string/boolean/array/object 各按 JSON 类型判）；
- **R2 区间合法**：有 `minimum` / `maximum` 的默认值必须落在闭区间内，`exclusiveMinimum` /
  `exclusiveMaximum` 为 true 时边界值也判红；`minimum > maximum` 的倒置区间同样报错；
- **R3 枚举与长度合法**：有 `enum` 的默认值必须是枚举成员（按类型严格比较，避免 Python 里
  `True == 1` 的误判）；有 `minLength` / `maxLength` 的字符串默认值、有 `minItems` /
  `maxItems` 的数组默认值、有 `pattern` 的字符串默认值必须满足；
- **R4 自证下限（ADR 0165）**：default 总数 ≥ 40、带 type ≥ 40、带约束 ≥ 35、带数值区间 ≥ 30、
  带枚举 ≥ 2、query 参数默认值 ≥ 30、components.schemas 默认值 ≥ 5；文件缺失 / YAML 解析
  失败 / 不支持的 type 或约束形状 / 低于下限退出码 2，违反约束退出码 1。

类型不符且同一 schema 带数值区间时（如 `type: integer` 写 `default: "0"`）只按 R1 报红，
不把同一处问题再判成解析退化；`default` 与 `type` 完全不沾边（例如 string schema 带数值区间）
才归入解析退化。

## 现状盘点（首跑实测）

| 项 | 实测 |
|---|---|
| `default` 总数 | 48 处 |
| 带 `type` | 48 处 |
| 带任一约束（区间 / 枚举 / 长度 / 正则） | 47 处 |
| 带数值区间 | 45 处 |
| 带枚举 | 2 处 |
| query 参数默认值 | 41 处 |
| `components.schemas` 默认值 | 7 处 |
| 违反自身约束 | 0 处 |

首跑零既有漂移。

## 反向验证

`/tmp/m181_rev.py`，21 段变异 + 基线绿 + 复位后绿（23/23）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | payments `size` 默认 20→0（小于 minimum 1） | exit 1 |
| V2 | payments `size` 默认 20→150（大于 maximum 100） | exit 1 |
| V3 | trialDays 默认 14→0（小于 minimum 1） | exit 1 |
| V4 | 批量出单 `limit` 默认 500→600（大于 maximum 500） | exit 1 |
| V5 | `periodUnit` 默认 `DAY`→`YEAR`（不在 enum） | exit 1 |
| V6 | integer schema 的默认值写成字符串 `'0'` | exit 1 |
| V7 | boolean schema 的默认值写成整数 `1` | exit 1 |
| V8 | payments `size` 的 minimum 改成 101 > maximum 100 | exit 1 |
| V9 | payments `page` 加 `exclusiveMinimum: true` 且默认值等于 minimum | exit 1 |
| V10 | `periodUnit` 加 `minLength: 4`，默认 `DAY` 长度 3 | exit 1 |
| V11 | `periodUnit` 加 `pattern: '^MO'`，默认 `DAY` 不匹配 | exit 1 |
| V12 | payments `size` 默认 20→30（仍在 1..100，正对照） | exit 0 |
| V13 | payments `page` 的 `type: integer` 改成不支持的 `uuid` | exit 2 |
| V14 | `MIN_DEFAULTS` 抬高到 99 | exit 2 |
| V15 | `MIN_TYPED` 抬高到 99 | exit 2 |
| V16 | `MIN_CONSTRAINED` 抬高到 99 | exit 2 |
| V17 | `MIN_RANGED` 抬高到 99 | exit 2 |
| V18 | `MIN_ENUM` 抬高到 99 | exit 2 |
| V19 | `MIN_QUERY` 抬高到 99 | exit 2 |
| V20 | `MIN_SCHEMA` 抬高到 99 | exit 2 |
| V21 | `docs/openapi.yaml` 缺失 | exit 2 |

## 关键取舍

- **递归整份契约而不是只遍历 `paths`**：7 处请求体字段默认值在 `components.schemas` 下，
  只扫 query 参数会漏掉它们；递归同时按 `type` / 约束键识别 schema，避免把 `responses.default`
  响应键误当成默认值；
- **枚举严格按类型比较**：Python 里 `True == 1`、`1 == 1.0` 为真，直接 `in` 会把布尔默认值
  错配到整数枚举或反过来；
- **类型不符与解析退化分开**：`default: "0"` 配 `type: integer` 是明确的契约矛盾（exit 1），
  不应被解析器当成「形状不认识」而升级成 exit 2；
- **只校验 schema 自身约束**：默认值与后端行为的比对已由 ADR 0226 的 query 默认值守卫覆盖；
  header / cookie 参数当前没有 `default`，将来出现会自然被递归收集并纳入下限计数。

## 已知限制

- 只校验 schema 内联约束（`type` / `minimum` / `maximum` / `exclusive*` / `enum` /
  `minLength` / `maxLength` / `pattern` / `minItems` / `maxItems`），不解析 `$ref` 指向的复合
  约束（如 `allOf` / `oneOf` / `anyOf`）；
- 不校验 `default` 与后端实际兜底默认值是否一致（M179 只覆盖 query 参数与 `@RequestParam`，
  请求体字段的兜底行为没有统一静态判据）；
- 不校验 `format`（如 `date-time`）与默认值是否匹配，也不校验生成客户端的类型映射；
- 不扫描 SDK、前端或文档里复述的默认值。

## 顺带修复（CI 跨月抓到）

M181 推送后 CI 的 console job 在 2027-01-01 跑前端单测失败：`SettlementListView.spec.ts` 的月报
夹具固定写 `2026-12`，而组件默认取当月；用例此前在 2026-12 内运行全绿，跨月后默认月变成
`2027-01`，两处断言随之失败。已在该 spec 的 `beforeEach` 用 `vi.useFakeTimers({ toFake: ['Date'] })`
把系统时间冻结到 `2026-12-15 12:00`，`afterEach` 调 `vi.useRealTimers()` 还原，并重新跑通
前端四项检查（test / lint / format:check / build）。

## 影响

- 新增第 72 个脚本 `scripts/check_contract_defaults.py`，接进 CI 的 `console` job
  （紧随 `check_query_param_defaults.py`）；
- `docs/operations.md` 新增本节说明并同步脚本总数 71 → 72、分布 `docs` 33 + `console` 39、
  序号 26–72；ci.yml 注释 71 → 72；
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 同步。
