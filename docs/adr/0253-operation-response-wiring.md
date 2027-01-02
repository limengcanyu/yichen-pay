# ADR 0253：每个 OpenAPI 操作的成功响应 schema 必须与控制器返回类型接线

## 背景

M203 / ADR 0251 把 `ConsoleViews.java` 的 117 个视图 record 与契约 schema 全量配对了，
M204 / ADR 0252 把控制器返回的 20 个 service record 与契约 schema 全量配对了。两份守卫都只
回答「某个 record 的字段形状是否等于某个 schema」，但没有回答**「这个端点的成功响应到底指向
哪个 schema」**：

- `OpenApiContractTest` 只反射「路径 + HTTP 方法」集合，不读 operation 的 response schema；
- M203 / M204 按返回类型闭包配对 record ↔ schema，不检查路径对应的 `responses.2xx`；
- 前端类型守卫与 `check_page_items_contract.py` 只覆盖部分 GET 分页链路，普通单对象、数组、
  写操作与文件下载响应均无人核对。

于是把 `GET /api/payments/{orderNo}` 的 200 `$ref` 改成另一个已存在 schema、把数组元素换成
另一个 record、把分页容器换成另一张页、或把 `ResponseEntity<byte[]>` 的下载响应声明成 JSON，
所有测试与静态守卫仍然全绿，而前端 / SDK / 第三方按契约生成的客户端拿到的形状全错。

## 决策

**新增第 82 个脚本 `scripts/check_operation_response_schemas.py`（CI 的 console job 里运行，
脚本总数 81 → 82、`console` job 42 → 43、序号 82），以「HTTP 方法 + 归一化路径」为锚点，
逐操作核对 OpenAPI 成功响应 schema 与控制器返回类型。**

- **R1 操作集合双向相等**：从 `app` 包所有 `*Controller.java` 的 `@Get/Post/Put/Delete/PatchMapping`
  解析路径（支持类级 `@RequestMapping` 与 `value =` / `path =` 写法、方法注解字符串字面量路径），
  归一化路径变量为 `{}`，与 `docs/openapi.yaml` 的五种 HTTP 方法操作一一对应；后端多一个映射、
  契约多一个操作都报红；重复映射与重复路径声明也报红；每个操作必须恰好一个 2xx 成功响应。
- **R2 返回类型分类与契约接线**：显式识别五类返回形态，契约成功响应必须与它逐类相等：
  - `void`：成功响应不得声明 `content`，也不得 `$ref` 到共享响应；
  - `ResponseEntity<byte[]>`：恰好一种非 `application/json` 媒体类型，schema 必须是
    `{type: string, format: binary}`；
  - `List<T>`：成功响应只有 `application/json`，schema 为
    `{type: array, items: {$ref: <T 对应 schema>}}`；
  - `ConsoleViews.PageResponse<T>`：成功响应 `$ref` 到分页 schema，且该 schema 的
    `properties.items.items.$ref` 等于 `<T 对应 schema>`；
  - 直接返回 record：成功响应 `$ref` 指向该 record 对应的 schema；
  - 其他返回类型（`String` / `Map` / `Optional` / `ResponseEntity<Void>` / `byte[]` / 新容器等）
    直接报红，不允许新形态被静默跳过。
- **别名单一来源**：record 名 → schema 名复用 M203 的 `check_console_view_shapes.ALIASES` 与
  M204 的 `check_controller_response_shapes.ALIASES`，合并时若同名别名目标冲突直接解析失败；
  不另抄一份别名表。
- **R3 自证下限（ADR 0165）**：解析到的控制器 ≥ 20（24）、操作 ≥ 120（136）、直接 record ≥ 85
  （96）、数组 ≥ 12（15）、分页 ≥ 10（12）、下载 ≥ 4（5）、无响应体 ≥ 6（8）；低于下限或
  YAML / 控制器解析失败 exit 2，接线不一致 exit 1。
- **JSON 成功响应严格只允许 `application/json`**：避免同一操作同时声明 JSON 与别的媒体类型时，
  实际返回与文档任意一侧都能「对上」而无人裁决；当前 136 个操作全部满足。

**同步修契约**：首跑发现 `GET /api/console/statements/{statementId}/export.csv` 的 200 响应
`text/csv` schema 只写了 `{type: string}`，漏了 `format: binary`（同族 4 个下载端点
`ConsoleSettlementMonthStatementController.exportCsv`、`ConsoleSettlementMonthlyController`
导出 CSV / ZIP、`ConsoleReconciliationController` 导出 items.csv 都写了，只有
`ConsoleSettlementStatementController.exportCsv` 漏写）。补上 `format: binary`，使五个
`ResponseEntity<byte[]>` 下载响应口径一致。

## 首跑实测

修契约前首跑退出码 1，命中 1 处真实缺口：

```
[FAIL] 操作成功响应与控制器返回类型接线不一致：1 处（ADR 0253）
  - console/ConsoleSettlementStatementController.java:exportCsv（GET /api/console/statements/{}/export.csv，返回 ResponseEntity<byte[]>）：下载响应 `text/csv` 的 schema 应为 {type: string, format: binary}，实际 {'type': 'string'}（ADR 0253）
```

契约补齐后基线通过（零既有漂移）：

```
[OK] 操作成功响应与控制器返回类型全部接线：136 个操作 / 24 个控制器（96 个 record、15 个数组、12 个分页、5 个下载、8 个无响应体）；集合双向相等、每操作唯一 2xx、成功响应 schema 逐端点命中返回类型（ADR 0253）
```

## 反向验证

`/tmp/m205_rev.py`，基线、复位与 23 组变异 / 4 组正对照全部符合预期（基线 / P1–P4 / 复位
exit 0；V1–V20 exit 1；V21–V23 exit 2）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE | 当前仓库状态 | exit 0：136 操作 / 24 控制器 / 96 record / 15 数组 / 12 分页 / 5 下载 / 8 无响应体 |
| V1 | `GET /api/payments/{orderNo}` 200 改指 `RefundDetail` | exit 1：响应 schema 接线错了 |
| V2 | `GET /api/plans` 数组 items 改指 `PlanPriceDetail` | exit 1：数组元素接线错了 |
| V3 | `PaymentPage.items.items` 改指 `Refund` | exit 1：分页元素接线错了 |
| V4 | `GET /api/console/payments` 200 改指 `RefundPage` | exit 1：分页元素接线错了 |
| V5 | ZIP 下载响应媒体类型改成 `application/json` | exit 1：下载响应被声明成 JSON |
| V6 | 删掉结算对账单导出 CSV 的 `format: binary`（首跑缺口） | exit 1：下载 schema 应为 string/binary |
| V7 | `POST /api/console/auth/logout` 204 加 JSON 响应体 | exit 1：void 却声明了响应体 |
| V8 | `POST /api/payments` 同时声明 201 与 202 | exit 1：2 个 2xx 成功响应 |
| V9 | 删掉 `GET /api/plans` 的 200 响应 | exit 1：0 个 2xx 成功响应 |
| V10 | 新增 `GhostController` 映射 `GET /api/ghost` | exit 1：后端映射在契约里不存在 |
| V11 | 契约新增 `/api/ghost` 操作 | exit 1：无控制器映射方法对应 |
| V12 | `PaymentController.get` 返回类型改 `SubscriptionDetail` | exit 1：响应 schema 接线错了 |
| V13 | `PlanController.list` 返回 `List<PlanPriceDetail>` | exit 1：数组元素接线错了 |
| V14 | `listPayments` 返回 `PageResponse<RefundRow>` | exit 1：分页元素接线错了 |
| V15 | `logout` 返回类型从 `void` 改成 `ConsoleViews.UserView` | exit 1：成功响应缺少 content |
| V16 | `PlanController.get` 返回类型改 `String` | exit 1：不在支持的五类形态里 |
| V17 | `PaymentController.get` 返回类型改 `GhostResponse` | exit 1：契约 schema GhostResponse 不存在 |
| V18 | `POST /api/console/users` 201 改指 `ConsoleUser`（别名 `ConsoleUserRow` 被绕开） | exit 1：响应 schema 接线错了 |
| V19 | `PlanController` 的 `@GetMapping("/{planId}")` 改成 `/{planId}/ghost` | exit 1：后端映射在契约里不存在 |
| V20 | ZIP 下载响应再声明一个 `text/csv` 媒体类型 | exit 1：应恰好一种非 JSON 媒体类型 |
| V21 | `MIN_CONTROLLERS` 抬到 99 | exit 2：控制器解析退化 |
| V22 | `MIN_OPERATIONS` 抬到 999 | exit 2：操作解析退化 |
| V23 | `MIN_PAGE_RESPONSES` 抬到 99 | exit 2：分页响应解析退化 |
| P1 | 控制器方法改名 `get` → `getPayment` | exit 0：锚点按方法 + 路径，不按方法名 |
| P2 | 契约只改操作 summary | exit 0：非响应结构改动放行 |
| P3 | `@GetMapping("/{orderNo}")` 改成 `@GetMapping(value = "/{orderNo}")` | exit 0：注解属性写法等价 |
| P4 | `@RequestMapping("/api/payments")` 改成 `value =` 写法 | exit 0：类级前缀解析支持 value / path |
| RESET | 全部变异复位后重跑 | exit 0：基线恢复 |

## 关键取舍

- **新增脚本而不是扩展 M203 / M204**：M203 只读 `ConsoleViews.java`，M204 只从返回类型展开
  record 闭包；本脚本需要同时读控制器映射注解与契约 paths / responses，并逐操作核对分页 / 数组 /
  下载 / 无响应体五类接线。新脚本复用两边的 `ALIASES`，别名表仍只有一份事实。
- **显式五类形态 + 未识别返回类型报红**：不静默跳过 `Map` / `String` / `ResponseEntity<Void>`
  等形态，正是为了防止将来新增端点时守卫悄悄漏掉；需要支持新形态时按报错显式补进脚本与 ADR。
- **`void` 不强制 204**：`POST /api/notifications/{provider}` 与 `POST /api/dev/payments/{orderNo}/pay`
  是合法的 200 空体（Spring 默认 200），所以只判「无响应体」，不把状态码写死成 204。
- **下载响应要求 `format: binary`**：`ResponseEntity<byte[]>` 的语义是二进制文件流，OpenAPI 用
  `type: string, format: binary` 表达；`text/csv` 只写 `type: string` 会让生成客户端按文本字符串
  处理，同族 4 个端点已有正确写法，统一补齐而不是放宽判据。
- **别名冲突在合并时直接 exit 2**：M203 与 M204 的别名表各管一边 record，若将来出现同名
  record 被两边指到不同 schema，说明模型命名冲突，必须先人工裁决而不是让脚本任选其一。

## 已知限制

- 只静态解析控制器映射方法与 `docs/openapi.yaml`；运行时真正写出什么由既有集成测试与 e2e 覆盖。
- 操作路径变量按 `{}` 归一化，不比较变量名（变量名一致性由 `check_query_ranges.py` / 既有路径
  守卫负责）；不支持正则约束路径（`{id:\d+}` 会归一化成 `{}`）。
- JSON 响应严格要求媒体类型只有 `application/json`；将来若要支持 `application/problem+json`
  等需要显式扩展判据。
- 分页只校验 `$ref` 到分页 schema 且 `items.items.$ref` 命中元素 schema；分页容器四个字段的
  完整性由 M203 / M140 等既有守卫负责。
- 不展开 schema 内部字段（M203 / M204 已负责），不核对 HTTP 状态码是 200 还是 201（只要求
  唯一 2xx 且返回体形态一致）。

## 影响

- 新增 `scripts/check_operation_response_schemas.py`（第 82 个脚本，CI console job 在
  `check_controller_response_shapes.py` 后运行）。
- `docs/openapi.yaml`：`GET /api/console/statements/{statementId}/export.csv` 的 200 `text/csv`
  schema 补 `format: binary`。
- `docs/operations.md` 新增说明，并同步脚本总数 82、`docs` job 39 + `console` job 43、
  序号 26–82；`docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 登记 M205 / ADR 0253。
