# 更新日志

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 与语义化版本。
发布时先将 `Unreleased` 中的内容整理到对应版本，再创建 `vX.Y.Z` 标签。

## [Unreleased]

### 新增

- M211 控制台写操作前端请求体字段类型与必填性必须被契约接受（ADR 0259）：M152 / ADR 0152 只守
  请求体字段名集合与数组形态，M206 / ADR 0254 只守后端 record 标量类型与 required，M208 / M209
  只覆盖响应 interface，M210 只覆盖 `console.ts` 响应泛型；前端输入 interface、形参内联对象与
  调用点对象字面量里每个字段允许什么类型、哪些必填仍无人核对：契约 `integer` 前端写 `string`、
  契约 `string enum` 前端写宽 `string` 或联合多非法值、契约必填前端写成可选、契约不可空前端写成
  `T | null`、契约数组元素换类型、前端请求体多出契约没有的字段，TS 编译、mock 单测、lint、build、
  `OpenApiContractTest` 与既有静态守卫全绿。修法：新增第 87 个脚本 `check_console_request_types.py`
  （CI console job，总数 86→87、docs 39 不变、console 47→48）——R1 按 `export async function`
  切块并重解析 `http.post/put/patch/delete` 第二个实参，覆盖 25 个带请求体写操作 / 64 个字段
  （命名输入 interface、形参内联对象、调用点对象字面量回溯形参类型与 `?`、数组元素），展开 /
  未知写法 / 非标识符实参 exit 2；R2 按「方法 + 归一化路径」定位契约 `application/json`
  requestBody schema 并复用 M209 `ts_shape` / `contract_shape`；R3 方向「前端可提交类型 ⊆ 契约
  接受」——契约必填不得可选或缺失、前端不得放 null 进不可空字段（契约可空而前端不接受 null 不
  报红）、标量族一致、契约 enum 前端只能子集且不得写宽 string、数组递归核对元素、前端多字段 /
  缺必填字段报红、契约 requestBody 必填而整包形参可选报红，前端更严格不报红；R4 自证下限八项
  （退化 exit 2、差异 exit 1）。首跑抓到 2 处同源真实漂移：支付 / 退款人工结案共用的
  `MarkManualReviewInput.conclusion` 前端写成宽 `string`，契约是 4 值 enum
  （`ManualReviewConclusion`）；`types.ts` 新增 `ManualReviewConclusion` 命名类型别名并收窄字段，
  `ManualReviewAction.vue` 的 `CONCLUSION_OPTIONS` 与 `conclusion` ref 同步按 union 标注。修完基线
  零漂移：25 写操作 / 64 字段（标量 62 / 数组 2 / 契约 enum 5 / 字面量联合 5）；基线 + 复位 +
  10 正对照 + 28 变异 + 15 退化共 55/55 反向验证全部通过。
- M210 控制台 API 客户端调用声明的响应类型必须与契约成功响应接线（ADR 0258）：M94 / M99 只守
  `console.ts` 的「方法 + 路径」命中契约，M140 只守分页 GET 的 `PageResult<X>` 元素，M103 / M208 /
  M209 守的是 `types.ts` 类型定义形状，M205 守后端控制器 ↔ 契约、M206 守请求体；但
  `http.<method><T>` 的泛型 `T` 仍脱离契约：契约 2xx 换 schema 前端不改、换错已有 interface /
  数组元素 / 分页元素、省略泛型让 axios 返回 `any`、204 误写泛型、CSV/ZIP 下载写错 `Blob`，
  TS 编译、mock 单测、lint、build、`OpenApiContractTest` 与既有守卫全绿。修法：新增第 86 个脚本
  `check_console_response_types.py`（CI console job，总数 85→86、console 46→47）——复用 M103
  配对表构建 schema → TS 类型名反查（121 对：同名 82 + 别名 39；`PageResult` 一对多 12 个 Page），
  别名反证失败 / 同一 schema 配多个前端类型 exit 2；按导出异步函数切块（块内 >1 个 http 调用报红），
  逐调用核对契约唯一 2xx 成功响应：无 `content` 不得写泛型、二进制下载必须 `Blob`、JSON 对象
  `$ref` ↔ 反查 TS 类型、数组 `items.$ref` ↔ `X[]` / `Array<X>`、分页 `$ref` ↔ `PageResult<X>`
  且匹配 `items.items.$ref`，其他形态显式报红；自证下限十一项（退化 exit 2、差异 exit 1）。
  首跑抓到 1 处真实漂移：`POST /api/console/payments/{orderNo}/close` 契约 200 指向
  `OpenPaymentDetail`（不含 `merchantId` / `refunds`），`closePayment` 却写 `ConsolePayment`；
  `types.ts` 新增 `OpenPaymentDetail`、`closePayment` 改用该类型，并从 M103 `UNPAIRED_SCHEMAS`
  删除过时豁免（同名 81→82 / interface 124→125 / 字段 849→859 / 未配对 schema 37→36；M208 必填
  685→694 / required+nullable 16→17；M209 配对 120→121 / 字段 849→859 / 标量 739→749 / nullable
  155→157）。修完基线零漂移（102 函数 / 102 调用：对象 72 / 数组 10 / 分页 12 / 下载 5 /
  无响应体 3），基线 + 复位 + 6 组正对照 + 26 组变异 + 20 组退化共 54/54 反向验证全部通过。
- M209 控制台前端字段类型形状必须与契约 schema 一致（ADR 0257）：M103 守字段名、M109 / M208 守
  `required` / `nullable` ↔ `?` / `| null`、M119 只守 inline 字面量联合；字段类型形状（契约
  `integer` 前端写 `string`、数组写成单对象或换元素类型、对象引用换另一个已有 schema、nullable
  反向、命名类型别名 `LedgerIntegrityIssue` 展开后与契约 enum 不一致）无人核对，TS 编译、mock
  单测、lint、build、`OpenApiContractTest` 与既有守卫全绿。修法：新增第 85 个脚本
  `check_console_type_shapes.py`（CI console job，总数 84→85、console 45→46）——复用 M103
  `ALIASES` 配对单一来源（120 对，别名反证失败 exit 2）；R2 标量族映射（TS `string` 允许接
  契约 enum / 字符串枚举 `$ref`）；R3 字面量联合（含 `export type` 命名别名展开）与契约 enum
  取值集合相等，报错列出多 / 少的字面量；R4 对象引用 ↔ `$ref` / 单 `$ref` 的 `allOf`、数组
  `T[]` / `Array<T>` ↔ `type: array` + `items` 递归，引用按同一张 `ALIASES` 解析；R5 契约
  `nullable` 与 TS `| null` 双向一致；R6 泛型 `PageResult<T>.items: T[]` 元素须为 `$ref` 对象
  schema；R7 自证下限十二项（schema ≥ 100 / interface ≥ 80 / 同名 ≥ 70 / 配对 ≥ 110（120）/
  别名 ≥ 30（39）/ 字段 ≥ 800（849）/ 标量 ≥ 700（739）/ 数组 ≥ 40（50）/ 对象引用 ≥ 25（32）/
  字面量 ≥ 20（28）/ nullable ≥ 100（155）/ 命名类型别名 ≥ 2（2），退化 exit 2、差异 exit 1）。
  首跑抓到 2 处真实漂移：`LedgerIntegrityFinding.merchantId` 契约漏 `nullable: true`（描述写
  孤儿凭证为 null、TS 为 `? | null`）已补；`PlanPriceMigrationBatch.merchantId` 数据库
  `NOT NULL` 且 Java record 非空，契约 `required` 漏写、TS 写 `? | null`，契约补 required、TS
  改 `merchantId: string`（M208 必填字段 684→685）；`LedgerIntegrityIssue` 两个字段展开别名后
  7 值一致。修完基线零漂移（120 对 / 849 字段：标量 739 / 字面量 28 / 对象引用 32 / 数组 50
  含泛型 12 / nullable 155）；基线 + 17 组变异 + 11 组退化 + 4 组正对照 + 复位反向验证 34/34
  全通过。
- M208 契约必填与前端可选性的守卫覆盖显式别名（ADR 0256）：M103 / ADR 0186 已用 `ALIASES`
  把改名结构纳入字段名比对，但 M109 / ADR 0157 的 `check_contract_required.py` 仍只比同名结构，
  别名配对上的 `required` / `nullable` ↔ 前端 `field?` / `| null` 从未核对；整张响应 schema
  漏写 `required` 也被当成「不表态」放过；`PaymentBrief` 因注释与 `export interface` 同行被两个
  解析器同时漏掉。首跑抓到 4 条真实不一致：`SubscriptionPaymentMethod` 整张漏 `required`（补齐
  `id` / `subscriptionId` / `provider` / `status` / `createdAt` / `updatedAt`）、`Plan.merchantId`
  前端写成可选可空（改为 `string`）、`Refund` / `RefundDetail` 的 `required` 漏
  `merchantOrderNo`（补齐）。修法：不新增脚本（总数仍 84、仍在 docs job）——配对集合改为同名
  81 ∪ M103 `ALIASES` 39 对共 120 对（别名逐项反证，配对表失效 exit 2）；配对响应 schema 必须
  显式声明 `required`；逐字段核对 684 个必填字段与 16 个 required+nullable 字段；`IFACE` 正则
  兼容同行前置注释并删除过时的 `PaymentBrief` 豁免（M103 同名 80→81 / 字段 840→849 / 未配对
  schema 38→37）；自证下限六项（schema ≥ 100 / interface ≥ 80 / 同名 ≥ 70 / 配对 ≥ 110（120）/
  别名 ≥ 30（39）/ required ≥ 110（120），退化 exit 2、差异 exit 1）；基线 + 11 组变异 + 4 组
  下限退化 + 2 组正对照 + 复位反向验证 19/19 全通过。
- M207 record 的嵌套对象与数组元素与契约 schema 接线（ADR 0255）：M203 / M204 / M206 只守
  record 顶层字段与标量类型，对象字段与数组元素只检查存在；被引用 record 换成另一张已配对
  schema、`allOf` 可空引用换目标、数组元素换 record、标量数组 `items` 类型漂移或
  `List<Map<...>>` 等不支持形态，既有守卫仍全绿。修法：新增第 84 个脚本
  `check_nested_record_wiring.py`（CI console job，总数 83→84、console 44→45）——以 M203
  `ConsoleViews` 117 + M204 响应闭包 20 + M206 请求体根 33 并集递归展开嵌套 record；R1 配对
  闭包（定义可唯一定位 + schema 配对，别名三表合并冲突 exit 2）；R2 对象字段 `$ref` / 单
  `$ref` 的 `allOf` 指向该 record 对应 schema；R3 数组 `List<T>` / `T[]` ↔ `type: array`，
  `items` 指向 record schema 或匹配的标量类型 / format，反方向形态与不支持类型报红；自证下限
  record ≥ 140 / 非标量字段 ≥ 65 / 对象 ≥ 28 / record 数组 ≥ 30 / 标量数组 ≥ 6（退化 exit 2、
  差异 exit 1）；首跑零漂移：146 个 record / 72 个非标量字段（32 对象、33 record 数组、
  7 标量数组）；基线 + 19 组变异 + 5 组正对照 + 复位反向验证 24/24 全通过。
- M206 每个 OpenAPI 操作的请求体 record 与契约 requestBody schema 逐端点接线（ADR 0254）：
  响应侧 M203 / M204 / M205 已闭合，请求侧只有 M152 覆盖控制台字段名（不比类型、基本类型
  required 与 `requestBody.required`）；开放 API 请求体无守卫。首跑抓到
  `ConsoleSettlementController.reverse` 契约 `requestBody.required: true`（`reason` 必填）与
  控制器 `@RequestBody(required = false)` 不一致，已去掉 `required = false` 对齐。修法：新增
  第 83 个脚本 `check_request_body_shapes.py`（CI console job，总数 82→83、console 43→44）——
  R1 契约带 requestBody 的操作与控制器带 `@RequestBody` 的映射按「方法 + 归一化路径」双向
  相等；R2 原始报文白名单（通知 JSON / form，schema string），结构化请求体严格
  `application/json`，record / `List<record>` ↔ `$ref` / 数组 items，别名复用 M203 + 2 组
  请求体别名（冲突 exit 2），限定名与同名消歧，字段名双向、标量类型、数组容器、基本类型
  required、`requestBody.required` ↔ `@RequestBody(required=false)`；R3 自证下限（控制器 ≥ 20 /
  请求体操作 ≥ 35 / 结构化 ≥ 34 / 数组 ≥ 2 / 原始报文 ≥ 1 / 字段 ≥ 100 / 标量 ≥ 95，退化
  exit 2）；修完基线零漂移（38 请求体操作 / 24 控制器 / 37 结构化含 2 数组 / 1 原始报文 /
  111 字段 / 109 标量）；基线 + 29 组变异 + 5 组正对照 + 复位反向验证 36/36 全通过。
- M205 每个 OpenAPI 操作的成功响应 schema 与控制器返回类型逐端点接线（ADR 0253）：M203 / M204
  只比对返回 record 与契约 schema 的形状，`OpenApiContractTest` 只看路径与方法，没人核对端点
  2xx 指向哪个 schema；把 200 `$ref` 改成另一个已有 schema、换掉数组 / 分页元素或把下载响应
  声明成 JSON，所有测试与静态守卫仍全绿。首跑抓到 `GET /api/console/statements/{statementId}/export.csv`
  的 200 `text/csv` schema 漏 `format: binary`（同族 4 个下载端点均已声明），已补契约。修法：
  新增第 82 个脚本 `check_operation_response_schemas.py`（CI console job，总数 81→82、
  console 42→43）——R1 24 个控制器与契约 136 个操作按「方法 + 归一化路径」双向相等、每个
  操作唯一 2xx；R2 显式识别 void / `ResponseEntity<byte[]>` / `List<T>` / `PageResponse<T>` /
  直接 record 五类返回形态并逐类核对成功响应 schema 接线，别名复用 M203 / M204 两张表，未识别
  返回类型直接报红；R3 自证下限（控制器 ≥ 20 / 操作 ≥ 120 / record ≥ 85 / 数组 ≥ 12 / 分页 ≥ 10 /
  下载 ≥ 4 / 无响应体 ≥ 6，退化 exit 2）；修完基线零漂移（136 操作 / 24 控制器 / 96 record /
  15 数组 / 12 分页 / 5 下载 / 8 无响应体）；基线 + 23 组变异 + 4 组正对照 + 复位反向验证全通过。
- M204 控制器返回的 service record 与契约 schema 全量配对（ADR 0252）：M203 只覆盖
  `ConsoleViews.java` 的 117 个控制台视图 record，控制台包外仍有开放 API / 对账 / 计费 /
  套餐的 20 个响应 record 由控制器直接返回；`OpenApiContractTest` 只看路径与方法、前端类型
  守卫只看 TS ↔ 契约，后端多字段 / 改名时全绿。首跑抓到 `ReconTicket` 后端一直返回
  `resolvedBy` / `resolvedAt`（OPEN 工单为 null），契约与前端 `types.ts` 都漏写。修法：新增
  第 81 个脚本 `check_controller_response_shapes.py`（CI console job，总数 80→81、
  console 41→42）——以 24 个控制器 / 136 个映射方法的返回类型为锚点递归展开 20 个响应
  record 闭包，R1 闭包内全部配对契约 schema（同名自动 + 7 组 `ALIASES` 可反证，返回叶类型
  找不到 app record 也报红）；R2 字段名双向（契约可选字段允许投影缺席）；R3 复用 M203 标量
  类型族映射；R4 `long` / `int` / `boolean` 必须在 required；R5 自证下限（控制器 ≥ 20 /
  方法 ≥ 120 / record ≥ 18 / 字段 ≥ 150 / 标量 ≥ 140，退化 exit 2）；同名 record 不同定义
  冲突报红。同步补契约 `ReconTicket` 与前端 `ReconTicket` 两个可选可空字段；修完基线零漂移
  （20 组 / 169 字段 / 158 标量）；基线 + 复位 + 18 组变异 / 正对照反向验证全通过。
- M203 控制台视图 record 与契约 schema 全量配对（ADR 0251）：ADR 0185 只登记退款一组，
  `ConsoleViews.java` 117 个 record 里 116 个没有守卫；`OpenApiContractTest` 只反射路径与方法，
  前端类型守卫只看 TS ↔ 契约，后端 record 改名 / 改类型时全绿而契约与响应脱节。首跑挖出 26 处
  真实缺口：契约 `Subscription` 漏后端实际返回的 5 个字段（periodUnit / periodLength /
  periodAnchorDay / pendingPlanCode / pendingAmountMinor，账期快照与待生效变更），前端
  `Subscription` 同补；5 个月报 schema（CoverageRow / CoverageView / DriftTotals / DriftField /
  DriftScanView）缺 `required` 致 21 个基本类型字段被写成可选，DriftView 一并补 required。
  修法：扩展既有 `check_console_view_shapes.py`（不新增脚本、总数仍 80，仍在 console job）——
  117 个 record 全部配对（同名自动 + 24 组 `ALIASES`），R2 字段名双向（契约可选字段允许列表
  投影缺席）、R3 标量类型族映射（含 LocalDate、整数族）、R4 基本类型必须在 required、R5 自证
  下限（record ≥ 110 / 字段 ≥ 650 / 标量 ≥ 500，退化 exit 2）。修完基线零漂移（117 组 /
  723 字段 / 662 标量）；反向验证基线 + 复位 + 17 组变异 / 正对照全通过。
- M202 现行文档点名的验证测试类必须真实存在（ADR 0250）：`docs/security-audit.md`、`docs/operations.md`、
  `docs/api.md`、`docs/code-style.md` 与 `CONTRIBUTING.md` 用反引号点名测试类作为「已验证」证据
  （12 篇现行文档 16 处 / 11 个唯一测试类）；测试改名 / 拆分 / 删除后文档仍指着不存在的类，构建
  与静态守卫全绿。历史叙述里已有陈旧名（`AGENTS.md` / ADR 0038 / 0116 / 0203），说明漂移真实存在，
  但历史快照不追改。修法：新增第 80 个脚本 `check_doc_test_refs.py`（CI docs job，总数 79→80、
  docs 38→39）——R1 反引号里的 `XxxTest` / `XxxIT` 必须在模块 `*/src/test/java/**/*.java` 有同名
  文件；R2 测试类 ≥ 100；R3 文档 ≥ 6 / 引用 ≥ 8 / 唯一 ≥ 8，低于下限或读文件失败 exit 2、引用
  缺失 exit 1；只扫 README（剔除 `## Roadmap`）/ CONTRIBUTING / SECURITY / `docs/*.md`，不扫
  ADR / AGENTS / CHANGELOG；全大写常量不误判，重复引用不算错；首跑零既有漂移（12 篇 / 16 处 /
  11 个唯一 / 170 个测试类），14 段反向验证全通过
- M201 会话 Cookie 加固声明必须与 yml 和 CSRF 装配一致（ADR 0249）：`docs/security-audit.md` 的
  M-6 写着会话 Cookie 显式 `HttpOnly`、`SameSite=Lax`，CSRF Cookie 复用同一组 `SameSite` /
  `Secure` 配置且保持 `HttpOnly=false`；ADR 0247 的 R7 只守 `Secure` 默认关闭与超时 30 分钟，
  `server.servlet.session.*` 也不是 `yichen.*` 键，R2 看不到 `@Value` 默认值漂移。修法：复用第 44 个
  脚本 `check_config_defaults.py` 加 R8——审计锚点与 yml 的 `http-only` / `same-site`、
  `ConsoleSecurityConfig` 两处 `@Value` 默认值、`withHttpOnlyFalse()` 与
  `csrfTokenRepository(cookieSameSite, cookieSecure)` / CookieCustomizer 装配互证；SameSite 支持
  `Lax` / `Strict` / `None` 不写死；自证下限 ≥ 6 处，锚点缺失 / 重复 / 文件缺失 exit 2、值不一致
  exit 1；R8 摘要并入原 `[OK]` 行并同步 operations 引用段；不新增脚本（总数仍 79）。首跑零既有
  漂移（6 处）；19 段反向验证（基线 + V1–V10 变异 + D1–D5 重复锚点 + P1–P2 正对照 + 复位）全通过
- M200 README 运行时承诺必须与适配器和脚本一致（ADR 0248）：`check_readme_examples.py` R6
  只守来自 `application.yml` 的配置默认值，README 还手抄三组非 yml 常量——Stripe 通知「超过
  5 分钟拒绝」↔ `StripePaymentGateway` 的 `Duration.ofSeconds(300)`、`HEALTH_TIMEOUT` 默认
  120 秒 ↔ `scripts/smoke.sh`、压测「失败率低于 1%、p95 低于 800 ms」↔ `scripts/load-test.js`
  的 `rate<0.01` 与 `p(95)<800`；改代码常量后 README 仍写旧值而所有构建全绿，ADR 0246 已知限制
  点名 Stripe 窗口未纳入。修法：复用第 55 个脚本 `check_readme_examples.py` 加 R7——三个 README
  锚点与对应适配器 / 脚本来源各恰好 1 处，按秒 / 百分比小数 / 容差比较（`ofSeconds(300)` ↔
  `ofMinutes(5)`、`1%` ↔ `1.0%`、`800 ms` ↔ `800ms`、`rate<0.01` ↔ `rate<0.010`）；自证下限
  3 个锚点 / 4 个取值；锚点缺失 / 多次 / 来源文件缺失或解析不到 / 低于下限 exit 2，值不一致
  exit 1；不覆盖无数字的文档承诺，不新增脚本（总数仍 79）；首跑零既有漂移（3 锚点 / 4 取值），
  20 段反向验证全通过
- M199 安全审计报告里的默认值必须与 application.yml 一致（ADR 0247）：`docs/security-audit.md`
  复述着调试端点默认 `false`、请求体默认 1 MiB（两处）、Outbox 默认每小时清理一次且 SENT 7 天 /
  DEAD 30 天 / PENDING 30 天、会话 Secure 默认关闭且超时 30 分钟、登录失败默认 10 次 / 5 分钟；
  ADR 0201 只守注解 ↔ yml 与 `docs/operations.md` 配置参考表，ADR 0245 只守 README 使用章节，
  ADR 0242 只守安全审计镜像 tag，改 yml 默认值后审计报告仍写旧值而 CI 全绿。修法：扩展第 44 个
  脚本 `check_config_defaults.py` 加 R7——审计 11 处安全默认值逐项对 yml（请求体 MiB 按字节、
  会话超时按秒、登录窗口分钟 ↔ 秒、清理间隔每小时 ↔ 3600000ms），单值锚点各恰好 1 次、MiB
  声明至少 2 处、自证下限共 ≥ 11 处；锚点缺失 / 多次 / 文件缺失 / 低于下限 exit 2，值不一致
  exit 1；R7 摘要并入原 `[OK]` 行并同步 operations 引用段，不追改历史验证数字，不新增脚本
  （总数仍 79）；首跑零既有漂移（11 处），23 段反向验证全通过
- M198 SDK 默认参数必须与 Javadoc 和文档一致（ADR 0246）：`YichenPayClient.Builder` 三个字段
  初始化（请求超时 10 秒 / 最大重试 2 次 / 退避基数 200 毫秒）只定义一次，但 Javadoc、
  `docs/sdk.md`（`maxRetries` 默认 2、退避 `200ms × 次数`）与 README（默认重试 2 次）各自
  手抄；改字段初始化不会让编译或测试失败（测试显式传入 maxRetries / retryBackoff），ADR 0183
  的 `check_sdk_protocol.py` 只守端点与协议字面量。修法：同一脚本加 R4——Builder 字段初始化
  与同字段 Javadoc 各恰好 1 处（Duration 统一换算毫秒，`ofSeconds(10)` 等价 `ofMillis(10000)`），
  `docs/sdk.md` 两句声明与 README 一句声明各恰好 1 处并等于对应字段；自证下限 Builder 默认字段
  ≥ 3 / 文档默认声明 ≥ 3；锚点缺失、多次或字段解析不到 exit 2，值不一致 exit 1；不新增脚本
  （总数仍 79）；首跑零既有漂移（9 处），19 段反向验证全通过
- M197 README 使用说明里的配置默认值必须与 application.yml 一致（ADR 0245）：README 的
  「## 开发」到「## 发布」之间手抄着数值 `export` 样例（限流 120 / 10000 / 0、请求体 1048576、
  退款 60 / 60000）、`ENV`（默认 N）断言（审计保留 180、告警等待 900 / DEAD 阈值 50）、正文与
  注释里的请求体 1 MiB 及默认关闭 / 默认 `fake` 渠道措辞；ADR 0227 只守 ENV 名字命中 yml
  占位符，ADR 0201 只守 `docs/operations.md` 配置参考表，ADR 0222 / 0225 只守 `docs/api.md`，
  改 yml 默认值后 README 仍教人照抄旧值而构建全绿。修法：扩展第 55 个脚本
  `check_readme_examples.py` 加 R6——数值 `export ENV=N`、`ENV`（默认 N）、「默认 … N MiB」
  按字节换算、布尔措辞与三处默认渠道措辞捕获值分别等于 application.yml 默认值（复用
  `check_config_defaults.py` 的 yml 解析），锚点各恰好 1 次，自证下限数值 export ≥ 6 /
  ENV 默认断言 ≥ 3 / MiB ≥ 2 / 措辞默认 ≥ 5；只扫使用章节不扫 Roadmap 历史段，不新增脚本
  （总数仍 79）；首跑零既有漂移（16 处默认值），21 段反向验证全通过
- M196 文档站首页的模块表必须与 README 同源并与 Maven 依赖一致（ADR 0244）：ADR 0220 的
  `check_module_dependencies.py` 只校验 README 的「## 模块」表，M172 修正 README 后
  `docs/index.md` 同一张表仍写 `yichen-pay-app` 依赖 `core`（实际直接依赖 core、ledger、
  adapter-stripe），两张表的「职责」列也各自手抄。修法：扩展第 63 个脚本同时读取 README 与
  `docs/index.md` 两张表，模块集合与依赖列分别对根 pom / 各模块 pom 双向一致，职责列两表非空
  且逐字一致，自证下限含两表行数与职责配对；同步修正 `docs/index.md` 的 app 依赖；不新增脚本
  （总数仍 79）；首跑抓到 2 处沿袭漂移，20 段反向验证全通过
- M195 SDK 文档的 Maven 依赖示例坐标必须与项目当前版本一致（ADR 0243）：`docs/sdk.md` 的安装
  示例手抄 `io.github.rock:yichen-pay-sdk:0.1.0-SNAPSHOT`，根 `pom.xml` 改版本后 CI 全绿但照抄
  示例会解析不到本地安装的 SDK，groupId / artifactId 写错也无人核对；README 只有安装命令无依赖
  片段，`docs/openapi.yaml` 的 `info.version` 属契约版本元数据不纳入。修法：复用
  `check_release_coordinates.py` 新增第 9 项，校验 `docs/sdk.md` 的 `<dependency>` 块恰好 1 处，
  `<groupId>` / `<artifactId>` / `<version>` 各恰好 1 处且分别等于根 pom groupId、sdk 模块
  artifactId、根 pom version，`MIN_SDK_DOC_FIELDS = 3` 自证下限；不新增脚本（总数仍 79）；首跑
  零既有漂移，14 段反向验证全通过
- M194 安全审计报告的镜像 tag 复述必须跟部署坐标同步（ADR 0242）：ADR 0232 的
  `check_image_coordinates.py` 只守镜像坐标的部署 / 文档引用，留下 `docs/security-audit.md` L-3
  复述的 `maven:3.9-eclipse-temurin-21` / `eclipse-temurin:21-jre` / `postgres:16-alpine` 未纳入
  守卫；升级任一基础镜像后构建仍绿但安全审计报告仍写旧 tag，旧 tag 残留 / 重复也无人核对。
  修法：同一脚本加 R5——从 Dockerfile `FROM` 与 compose `postgres.image` 派生当前 tag 集合，
  校验 `docs/security-audit.md` 中三个仓库前缀的镜像 tag 各恰好 1 次且无旧 tag 残留（纯数字
  后缀按 host:port 跳过），`MIN_DOC_IMAGE_TAGS = 3` 并入 R4 自证下限；不新增脚本（总数仍 79）；
  首跑零既有漂移，15 段反向验证全通过
- M193 仓库与文档站元数据坐标必须与 remote 一致（ADR 0241）：ADR 0149 的
  `check_release_coordinates.py` 只扫文档，`mkdocs.yml` 的 `site_url` / `repo_url` / `repo_name` /
  `edit_uri`、根 `pom.xml` 项目级 `<url>` 与 `.github/ISSUE_TEMPLATE/config.yml` 安全报告 /
  文档站链接仍写着 `rock/yichen-pay` 与 `master`（实际 remote `limengcanyu/yichen-pay`、docs 发布
  分支 `main`），`mkdocs --strict` 与 CI 全绿但仓库按钮 / 编辑链接 / 安全披露入口均 404 或走错。
  修法：同一脚本新增第 6–8 项，从 origin slug 与 `docs.yml` 唯一推送分支派生期望值，校验
  `mkdocs.yml` 四字段、根 `pom.xml` 项目级 `<url>` 与 Issue 模板两条链接，`MIN_METADATA_FACTS = 7`
  自证下限；修正 7 处 stale 坐标，不新增脚本（总数仍 79）；首跑对修正前文件 exit 1 列出 7 处不一致，
  修正后 exit 0，15 段反向验证全通过
- M192 静态守卫必须读取全部告警规则文件（ADR 0240）：ADR 0239 只收敛规则文件接线，11 个内容型
  守卫仍各自硬编码 `ALERTS = ROOT / "deploy/observability/alerts.yml"`；新增第二个规则文件后新文件
  里的告警名 / 注解阈值 / 指标名 / label 取值 / 抓取选择器 / `app:端口` 全部漏扫且 CI 全绿。修法：
  抽共享模块 `scripts/observability_rule_files.py`（`rule_files()` / `all_text()`，空集 exit 2），
  11 个守卫全部改按全部 `alerts*.yml` 读取，`check_server_port.py` 的 `app:端口` 改为跨文件合计、
  测试文件改 glob；第 79 个脚本 `check_alert_rule_files.py` 加 R7 禁止单规则文件硬编码；脚本总数仍
  79，首跑 12 守卫全 `[OK]` 零既有漂移，31 段反向验证全通过
- M191 告警规则文件清单必须单一来源（ADR 0239）：`deploy/observability/alerts*.yml`（排除
  `alerts_test*.yml`）是 Prometheus 实际加载的规则文件，但清单被 `prometheus.yml` 的
  `rule_files`、CI `docs` job 的 `promtool … check rules`、`docs/operations.md` 本地命令与每个
  `alerts_test*.yml` 的 `rule_files:` 四处各自手抄；新增第二个规则文件只放进目录时任何现有检查
  都不失败。修法：新增第 79 个脚本 `check_alert_rule_files.py` 六段（R1 单源发现 / R2 Prometheus
  加载清单 / R3 CI 命令 / R4 运维文档本地命令 / R5 测试文件 `rule_files` / R6 自证下限），CI
  `docs` job 接线；首跑零既有漂移，33 段反向验证全通过
- M190 告警语义测试文件清单必须单一来源（ADR 0238）：`deploy/observability/alerts_test*.yml`
  是 `promtool test rules` 的输入，但 CI `docs` job 命令、`docs/operations.md` 本地复跑命令、
  `alerts_test.yml` 文件头运行示例各自手抄两个文件名，4 个静态守卫
  （`check_alert_coverage.py` / `check_alert_test_series.py` / `check_metric_label_values.py` /
  `check_ops_doc_counts.py`）各自硬编码文件数组；新增第三个测试文件只放进目录时任何现有检查都
  不会失败。修法：4 个既有守卫改为 `alerts_test*.yml` 目录 glob；新增第 78 个脚本
  `check_alert_test_wiring.py` 五段（R1 单源发现 / R2 CI 命令 / R3 运维文档本地命令 / R4 文件头
  注释 / R5 自证下限），CI `docs` job 接线；首跑抓到 `alerts_test.yml` 文件头注释漏掉
  `/rules/alerts_test_long_for.yml` 并修正，`alerts_test_long_for.yml` 注释不再写死「两个文件」；
  24 段反向验证全通过
- M189 e2e 断言条数必须单一来源（ADR 0237）：`check_smoke_wiring.py`（ADR 0194）只把
  `scripts/e2e.sh` 断言数当作下限（`MIN_E2E_ASSERTS = 20`），`README.md`「脚本依赖 `curl` 与
  `jq`，共 N 项检查」与 `docs/operations.md`「跑一遍 `scripts/e2e.sh`（N 项断言）」各自手抄，
  改大改小、重复或删句都不会让构建失败；盘点现行文档还发现两处都写 30 项，脚本实际 29 处
  （其中一条 `expect_jq` 带缩进，手工按行首 grep 容易漏数）。不新增脚本，扩展第 37 个
  `check_smoke_wiring.py` 加 R7——复用 `count_asserts()` 作为唯一实际条数，两处精确锚点各恰好
  命中 1 次且等于实际断言数（空白宽容），文件缺失 / 锚点 0 或 ≥2 次 / 数值不等 exit 1；同步把
  两处文档从 30 改正为 29，历史里程碑与验收记录里的旧数字不追改。17 段反向验证（基线 +
  V1–V12 + P1–P2 + T1 + 复位）全通过。
- M188 观测栈运行参数必须单一来源（ADR 0236）：ADR 0148 只校验观测栈拓扑引用能否解析，明确留下
  「不校验 `scrape_interval` 这类取值」；compose `prometheus` / `grafana` 的
  `profiles: ["observability"]`、`prometheus.yml` 的 `scrape_interval` / `evaluation_interval`、
  Grafana 的 `GF_AUTH_ANONYMOUS_ENABLED` / `GF_AUTH_ANONYMOUS_ORG_ROLE` /
  `GF_SECURITY_ADMIN_PASSWORD` 与 `docs/operations.md` 的命令 / 抓取间隔 / 匿名只读 / 管理员默认
  口令句各自手抄。改 profile 名后 `docker compose --profile observability up` 仍成功但观测栈不
  启动，匿名角色改成 `Editor` 后文档仍承诺只读（安全边界倒退），管理员密码变量改名后运维照文档
  设置旧变量、以为已改掉默认口令。新增第 77 个脚本 `check_observability_params.py` 五段——R1
  compose 两服务 `profiles` 各恰好 1 个非空字符串且相等，文档三条 `--profile` 锚点各命中 1 次且
  同名；R2 `scrape_interval` / `evaluation_interval` 为合法正时长（`Fraction` 精确换算秒），
  文档「抓取间隔 N 秒」等于 `scrape_interval`（支持 `1m` ↔ `60 秒`）；R3 匿名开关为真、角色严格
  `Viewer`、文档启动表行说明「总览面板，匿名只读」；R4 `GF_SECURITY_ADMIN_PASSWORD` 为
  `${ENV:-默认值}` 且文档变量名 / 默认值与 compose 相等；R5 自证下限（服务 ≥ 2 / profile 锚点
  ≥ 3 / 参数事实 ≥ 7 / 文档锚点 ≥ 6；解析退化、缺文件、YAML 失败、时长非法、低于下限 exit 2，
  不一致或锚点次数不对 exit 1）。首跑零既有漂移（profile=observability，2 服务 / 3 文档命令；
  抓取与评估 15s、文档 15 秒；匿名只读 Viewer；默认口令 `admin` 由 `GRAFANA_ADMIN_PASSWORD`
  覆盖；7 项参数事实 / 6 锚点）；47 段反向验证（V1–V38 一致性问题 exit 1 或解析退化 exit 2、
  P1 抓取间隔 `1m`↔`60 秒` 等价绿、P2 profile 同步 `obs` 绿、P3 管理员口令同步绿、T1–T4 下限
  抬高 exit 2）+ 基线 / 复位绿（47/47）。
- M187 本地辅助服务端口必须单一来源（ADR 0235）：ADR 0231 / 0234 只守应用监听端口与开发代理
  端口，PostgreSQL 5432、Prometheus 9090、Grafana 3000 仍分别手抄在 `docker-compose.yml` 三个
  服务的 `127.0.0.1:宿主:容器` 映射、`application.yml` 默认 `spring.datasource.url`、compose
  `app` 的 `DB_URL`、`scripts/smoke.sh` 的 `DB_URL`、Grafana provisioning 数据源 `url` 与
  `docs/operations.md` 的配置行 / 本地启动表 / 排障句里；改任一处漏改其余不会让构建失败，
  去掉 `127.0.0.1:` 还会让数据库与观测栈对局域网暴露而无人拦截。新增第 76 个脚本
  `check_local_service_ports.py` 五段——R1 compose 三服务各恰好 1 条 `127.0.0.1:宿主:容器` 且
  宿主 == 容器（1:1）、端口 1..65535、绑定地址必须 `127.0.0.1`；R2 `application.yml` 默认连接串
  等 PostgreSQL 宿主端口，compose `app` `DB_URL`（主机必须是 `postgres`）与 `smoke.sh` `DB_URL`
  等容器端口；R3 Grafana 数据源主机必须是 `prometheus` 且端口等于 Prometheus 容器端口；R4 运维
  文档四个精确锚点各恰好命中 1 次；R5 自证下限（服务 ≥ 3 / 端口事实 ≥ 6 / 绑定服务 ≥ 3 /
  消费者 ≥ 8；解析退化、缺文件、非整数、低于下限 exit 2，不一致或锚点次数不对 exit 1）。
  首跑零既有漂移（postgres 5432 / prometheus 9090 / grafana 3000 均 `127.0.0.1` 1:1；3 个绑定 /
  8 处消费者）；34 段反向验证（V1–V25 不一致或解析退化、P1–P3 三组端口同步正对照绿、T1–T4 下限
  抬高 exit 2）+ 基线 / 复位绿（34/34）；同步修正 `docs/operations.md` 开头把应用端口算进「三个
  端口都只绑 127.0.0.1」的文案。
- M186 应用端口剩余手抄面必须单一来源（ADR 0234）：ADR 0231 明确把控制台开发端口 5173 留在判据外；
  继续盘点发现 `yichen-pay-console/vite.config.ts` 的 `server.port: 5173` 与代理 `/api` 的
  `target: 'http://localhost:8080'`、`scripts/load-test.js` 默认 `BASE_URL`、`README.md` 的
  `npm run dev` 注释 / k6 Docker `host.docker.internal:8080` /「8080 直接对外暴露」、
  `docs/quickstart.md` 的开发地址 / 代理端口 / 服务默认监听端口、`docs/security-audit.md` 两处裸
  8080 文案仍各自手抄；`check_actuator_path.py` 与 `check_context_path.py` 的 `COMPOSE_PATH` 正则
  写死 `localhost:8080`，改应用端口后两个路径守卫解析不到 compose healthcheck 而假红。不新增脚本，
  扩展第 74 个脚本 `check_server_port.py` 加 R7——Vite `server.port` 作为开发端口单源（1..65535，
  取不到 / 重复 / 越界 / 缺文件 exit 2），代理 target 与 load-test 默认地址等于 `server.port`，
  README / quickstart / security-audit 共 7 个精确锚点分别等于开发端口或应用端口，自证下限开发端口
  ≥ 3 / 应用端口消费者 ≥ 9；同时两个路径守卫的 `COMPOSE_PATH` 改为捕获任意端口并只取路径组
  （group 2）。首跑零既有漂移（server.port=8080、vite=5173；开发端口 3 处 / 应用端口消费者 9 处）；
  29 段反向验证（V1–V12 端口变异 exit 1、V13–V14 / V18 exit 2、V15–V17 exit 1、V19 路径守卫端口
  参数化、P1 开发端口同步绿、P2 16 工件应用端口同步绿、T1–T2 下限抬高 exit 2）+ 基线 / 复位绿
  （29/29）。
- M185 Webhook 签名服务端与 SDK 必须用跨模块测试锁定互通（ADR 0233）：服务端 `WebhookSigner` 与
  SDK `WebhookSignatureVerifier` 各自实现 `HMAC-SHA256(secret, timestamp + "." + body)`；
  `check_sdk_protocol.py` 只守头名、`v1=` 前缀与 HMAC 算法名，不比对签名原文拼接方式；两侧现有
  测试各自用自己的 `sign()` 生成再自己 `verify()`，一侧把 `.` 改成 `:` 时两个模块单测与静态守卫
  仍全绿，真实回调验签全部失败，接收方通常只记日志或丢弃，等于悄悄关掉防重放与防伪造。给
  `yichen-pay-app` 增加 `yichen-pay-sdk` 的 `test` 作用域依赖（运行时模块依赖表不变，SDK 仍不依赖
  app 或 Spring），新增 `WebhookSignatureInteropTest` 四用例——服务端签名拼 `v1=` 通过 SDK 验签且
  等于共享已知向量；两侧对同一输入签名逐字相等且等于已知向量；篡改报文被拒「签名校验失败」；
  超时间窗被拒「签名已过期」。首跑 4 例通过（app 测试 692 → 696）；4 段代码变异（服务端拼接、
  SDK 拼接、两侧同步改拼接仍被已知向量拦住、SDK 前缀 `v1=`→`v2=`）+ 基线 / 复位（6/6）；初版反向
  脚本按裸文本替换命中 Javadoc 导致假绿，改为锚定代码表达式后全部变红。
- M184 镜像坐标必须单一来源（ADR 0232）：`docker-compose.yml` 与 `scripts/smoke.sh` 各写一份
  PostgreSQL 固定 digest（smoke 注释明确写「升级 PostgreSQL 时两处一起改」）；`prom/prometheus:v3.17.0`
  出现在 compose、CI 两次 `docker run`、`docs/operations.md` 两条本地命令与 `alerts_test.yml`
  文件头注释里；`Dockerfile` 两个 `FROM` 与 compose 三个外部镜像承诺固定 digest 但无守卫。第 75 个
  脚本 `check_image_coordinates.py`——R1 compose `postgres.image` 与 smoke `PG_IMAGE` 默认值逐字
  相等且固定 64 位 sha256；R2 compose `prom/prometheus:<tag>` 与 CI（2 处）、运维文档（2 处）、
  告警测试注释（1 处）全部相等；R3 Dockerfile 每个 `FROM`（≥ 2）与 compose 所有非 `build` 服务
  （≥ 3）必须固定合法 digest；R4 自证下限（PostgreSQL 锚点 ≥ 2 / Prometheus 引用 ≥ 6 / compose
  固定镜像 ≥ 3 / Dockerfile 基镜像 ≥ 2 / 固定 digest 合计 ≥ 5；解析退化 / 缺文件 / YAML 失败 /
  低于下限 exit 2，不一致或未固定 / 锚点次数不对 exit 1）；接进 CI 的 console job 紧随
  `check_request_body_defaults.py`。首跑零既有漂移（PostgreSQL 2 处同 digest；Prometheus 6 处一致；
  5 个镜像均固定合法 digest）；25 段反向变异（V1–V21 exit 1、V22–V25 exit 2）+ 正对照同步升级
  digest / tag 绿 + 5 段下限抬高 + 基线 / 复位绿（33/33）。
- M183 服务监听端口必须只有 `server.port` 一份来源（ADR 0231）：`application.yml` 的
  `server.port: 8080` 被手抄到 `Dockerfile` `EXPOSE`、`docker-compose.yml` 端口映射与 healthcheck、
  Prometheus 抓取 target 与 `alerts.yml` / `alerts_test.yml` 文案 `app:8080`、`smoke.sh` / `e2e.sh`
  默认地址、OpenAPI `servers[0].url` 以及运维 / README / SDK / 安全审计文档；改端口时任何一处漏改都
  不会让构建失败，而是流量送进无人监听的端口、healthcheck 卡住、抓取失败只表现成 `ServiceDown`、
  文档把调用方引到旧端口。第 74 个脚本 `check_server_port.py`——R1 配置单源 `server.port`（整数或
  `${ENV:默认端口}`）；R2 Dockerfile `EXPOSE` / compose 宿主与容器端口 / healthcheck；R3 Prometheus
  target 与两个告警文件的 `app:端口`；R4 `smoke.sh` 默认与容器端口、`e2e.sh` 默认 `BASE_URL`；
  R5 OpenAPI `servers`、运维 6 锚点（8 数字）+ README 4 锚点 + SDK 1 锚点各恰好命中 1 次、安全审计
  全部 `localhost:端口`；R6 自证下限（EXPOSE ≥ 1 / compose ≥ 3 / 观测 ≥ 3 / 脚本 ≥ 3 / 文档 ≥ 13 /
  OpenAPI ≥ 1 / 安全审计 ≥ 3；解析退化 / 缺文件 / 低于下限 exit 2，不一致或锚点 0 / ≥ 2 次
  exit 1）；接进 CI 的 docs job 紧随 `check_readme_examples.py`。首跑零既有漂移（server.port=8080；
  Dockerfile 1 处 / compose 3 项 / 观测 3 处 / 脚本 3 处 / 文档 13 处 / OpenAPI 1 处 / 安全审计
  3 处均一致）；30 段反向变异（V1–V27 exit 1、V28–V30 exit 2）+ 13 个工件同步改为 8081 的正对照绿 +
  7 段下限抬高 + 基线 / 复位绿（40/40）。
- M182 契约请求体字段的默认值必须与后端实际兜底行为一致（ADR 0230）：`docs/openapi.yaml` 的
  5 个请求体 schema 共 7 处字段级 `default`（`UpdateWebhookConfigRequest.enabled: true`、套餐
  `periodUnit: DAY` / `trialDays: 14` 在开放 API 与控制台各两处、批量出单 `limit: 500`、价目迁移
  `limit: 200`）承诺省略字段时后端按此处理，真正生效的是控制器 / 服务里的兜底表达式与同文件
  `static final` 常量；两边可各自漂移，M178 只比 query 参数与 `@RequestParam(defaultValue)`，
  M181 只看 `default` 是否满足自身约束。第 73 个脚本 `check_request_body_defaults.py`——R1 契约
  `requestBody` 引用的 schema 默认值与登记表双向一致；R2 后端证据文件 + 正则恰好命中 1 次，兜底值
  支持标量字面量与同文件常量（解析不到或不支持形状 exit 2）；R3 契约 default 与解析值类型严格相等，
  且同名 DTO record 恰好 1 个并含该字段；R4 自证下限（请求体操作 ≥ 30 / 唯一 schema ≥ 25 / 默认值
  schema ≥ 5 / 默认值 ≥ 7 / 证据 ≥ 7 / 文件 ≥ 4 / record ≥ 5）；接进 CI 的 console job 紧随
  `check_contract_defaults.py`。首跑零既有漂移（7 个默认值 / 5 个 schema / 7 条兜底一致 / 5 个后端
  文件 / 5 个 record / 35 个请求体操作）；20 段反向变异（V1–V18 exit 1、V19–V20 exit 2）+ 正对照绿 +
  7 段下限抬高 + 基线 / 复位绿（30/30）。
- M181 契约 schema 的默认值必须满足自身声明的约束（ADR 0229）：`docs/openapi.yaml` 里 48 处
  `default:`（41 处 query 参数 + 7 处请求体字段）与同一 schema 的 `type` / `minimum` / `maximum` /
  `enum` 等约束是紧挨着的两份声明；默认值落在非法区间、不在枚举里或类型不符时，按文档省略字段的
  调用方拿到的结果与契约承诺不符，此前没有守卫比对。首跑核对 48 处 default 全部合法（48 带 type /
  47 带约束 / 45 带数值区间 / 2 带枚举 / 41 query / 7 components.schemas，零既有漂移）。第 72 个
  脚本 `check_contract_defaults.py`——R1 默认值符合同一 schema 的 `type`（整数不接受 bool）；
  R2 数值默认值落在 `minimum` / `maximum` 闭区间内（`exclusive*` 边界值判红，倒置区间也判红）；
  R3 枚举成员（按类型严格比较）、字符串 `minLength` / `maxLength` / `pattern`、数组 `minItems` /
  `maxItems` 满足；R4 自证下限（default ≥ 40 / 带 type ≥ 40 / 带约束 ≥ 35 / 带区间 ≥ 30 / 带枚举 ≥ 2 /
  query ≥ 30 / components.schemas ≥ 5）；文件缺失 / 解析退化 / 低于下限 exit 2，违反约束 exit 1；
  接进 CI 的 console job 紧随 `check_query_param_defaults.py`。二十一段反向验证（V1–V11 红、
  V12 正对照绿、V13–V21 exit 2）+ 基线绿 + 复位后绿。顺带修复跨月时间炸弹：
  `SettlementListView.spec.ts` 的月报夹具固定 `2026-12` 而组件默认取当月，2027-01-01 的 CI
  console job 因此失败；已在 `beforeEach` 用 `vi.useFakeTimers({ toFake: ['Date'] })` 冻结
  `Date` 到 `2026-12-15 12:00`、`afterEach` 还原，前端四项检查复跑通过。
- M180 API 文档端点说明里的审计动作必须与后端实际记录一致（ADR 0228）：`docs/api.md` 端点表
  「说明」列手写着「写审计 `PAYMENT_CLOSE`」「写 `PLAN_REPRICE`」这类动作承诺，与控制器
  `auditRecorder.record(..., AuditAction.X, ...)` 是两份独立事实；动作换成另一个合法常量时 M114 的
  三方集合守卫与 M147 的留痕守卫都不会发现，拼错则审计页照文档查永远查不到。首跑抓到 7 行已列在
  端点表里的控制台写入口没写出实际动作（`POST /api/console/plans` 缺 `PLAN_CREATE`、归档缺
  `PLAN_ARCHIVE`、退款重放缺 `REFUND_REPLAY`、工单批量处理缺 `RECON_TICKET_RESOLVE`、批次重跑缺
  `RECON_BATCH_RERUN`、手动重扣缺 `CHARGE_RETRY`、手动回查缺 `CHARGE_RECOVER`），已补进文档。第 71 个
  脚本 `check_api_doc_audit_actions.py`——R1 端点表逐行（说明里动作声明集合等于该端点实际记录集合，
  漏写 / 多写 / 写错都报）；R2 全篇声明动作名必须是 `AuditAction` 枚举常量；R3 自证下限（docs 端点行
  ≥ 60 / 匹配控制台映射 ≥ 30 / 带动作端点 ≥ 12 / 表格声明 ≥ 12 / 全篇声明 ≥ 18 / 枚举 ≥ 30 /
  控制台映射 ≥ 80）；复用既有路径规范化、控制台端点解析、审计记录解析与枚举读取；解析退化 / 缺失 /
  低于下限 exit 2，不一致 exit 1；接进 CI 的 console job 紧随 `check_audit_actions.py`。补后 69 行
  端点 / 37 个匹配 / 15 个带动作端点 / 15 条表格声明 / 21 处全篇声明 / 46 个枚举 / 104 个映射全部
  一致；十六段反向验证（V1–V7 红、V8 正对照绿、V9–V16 exit 2）+ 基线绿 + 复位后绿。
- M179 用户文档里的环境变量名必须命中 `application.yml` 占位符（ADR 0227）：`README.md`、`docs/*.md`
  里的 `YICHEN_*` / `STRIPE_*` 是部署与排障时照抄的名字，Spring 对拼错、yml 里根本没有的占位符既不
  报错也不告警，只当它不存在、继续用默认值；ADR 0182 / 0211 / 0212 各守 README、quickstart 与 compose
  的一处，其余用户文档里的 ENV 名没有守卫。首跑核对 6 个文件 / 104 处 / 35 个唯一名全部命中 92 个
  yml 占位符（含 1 个故意反例豁免，零既有漂移）。第 70 个脚本 `check_docs_env_names.py`——R1 每个
  `YICHEN_*` / `STRIPE_*` token 必须在 `application.yml` 的 `${ENV:...}` 占位符里；R2 反例豁免
  `YICHEN_API_KYE` 恰好出现 1 次，重名、消失或进入 yml 都红；R3 自证下限含 ENV 文档 ≥ 5 / 出现 ≥ 80 /
  唯一名 ≥ 30 / yml 占位符 ≥ 60；扫描 `README.md` 与 `docs/*.md`，不扫 `docs/adr/` 与 `CHANGELOG.md`；
  解析退化 / 缺文件 / 低于下限 exit 2，名称不一致或豁免次数不对 exit 1；接进 CI 的 docs job 紧随
  `check_readme_examples.py`。十四段反向验证（V1–V7 红、V8 正对照绿、V9–V14 exit 2）+ 基线绿 +
  复位后绿。
- M178 契约 query 参数默认值必须与后端 `@RequestParam(defaultValue)` 一致（ADR 0226）：ADR 0159 的
  `check_contract_query_params.py` 只守住 query 参数名字与 `required`，从不比对 `schema.default` 与
  后端 `@RequestParam(defaultValue = "...")`；契约写 20 后端写 50、一边有一边没写都不会让任何构建
  失败。首跑核对 119 个参数 / 43 个操作 / 41 处默认值全部一致（零既有漂移）。第 69 个脚本
  `check_query_param_defaults.py`——R1 契约带 `schema.default` 的每个 query 参数在后端必须有相等的
  `defaultValue`；R2 后端每个 `defaultValue` 在契约必须有相等的 `schema.default`；R3 契约 query 参数与
  后端 `@RequestParam` 集合双向一致；R4 自证下限参数 ≥ 100 / 操作 ≥ 35 / 默认值配对 ≥ 35；复用
  ADR 0159 的路径规范化与属性解析，默认值按标量归一化成字符串比较；解析退化 / 重复 key / 非标量
  默认值 / 低于下限 exit 2，不一致 exit 1；接进 CI 的 console job 紧随 `check_contract_query_params.py`。
  十六段反向验证（V1–V10 红、V11–V16 exit 2）+ 基线绿 + 复位后绿。
- M177 API 文档其余限额与配置默认值必须与配置和代码常量一致（ADR 0225）：`docs/api.md` 除 ADR 0222
  守住的八组之外，还手写着人工结案备注 0–512 字 / 撤销原因 1–512 字、补账 / 红冲入口与退款回写等锁
  上限 3000ms、运营总览人工介入窗口默认 24 小时、账本一致性巡检默认 200 上限 1000、差异工单批量
  ids 与 remark 各 1..200、重跑差异对比每组明细最多 200 条、逾期收口宽限期默认 7 天；它们与
  `application.yml` 嵌套默认值、Java 常量、控制器 `@RequestParam(defaultValue)` 与 `requireRange`
  上限是两份独立事实，改配置或代码文档不跟着变。首跑核对 9 组 / 11 个数字全部一致（零既有漂移）。
  第 68 个脚本 `check_api_doc_remaining_limits.py` 九段——R1 结案备注 / R2 撤销原因对
  `ManualReviewService.NOTE_MAX`、R3 / R4 两个同名叶子键 `lock-timeout-ms` 按 yml 嵌套路径解析、
  R5 人工窗口、R6 账本巡检默认与上限对 `ledgerIntegrity` 注解与 `requireRange`、R7 批量工单 ids /
  remark 对 `MAX_BATCH_TICKETS` 与 `REMARK_MAX_LENGTH`（接口常量）、R8 重跑明细对
  `RERUN_DETAIL_LIMIT`、R9 逾期宽限对 yml；九个锚点各恰好 1 次、自证下限锚点 ≥ 9 / 数字 ≥ 11，
  解析不到或命中多处 exit 2，不一致或锚点数量不对 exit 1；接进 CI 的 docs job 紧随
  `check_alert_test_series.py`。十八段反向验证（V1–V13 红、V14–V18 exit 2）+ 基线绿 + 复位后绿。
- M176 告警测试 `input_series` 里的指标名必须可溯源到注册指标（ADR 0224）：`alerts_test.yml` /
  `alerts_test_long_for.yml` 的 `input_series` 手写指标名喂 `promtool`，但 `check_metric_names.py` 只扫
  `alerts.yml` 与面板 expr、label 守卫只看 label、`check_metric_label_values.py` 只看带 matcher 的取值域，
  测试序列名无人比对；`promtool test rules` 对不存在的指标名不报错，期望「不触发」的用例写错名等于
  喂空集、测试假绿。首跑核对 2 个文件 / 27 条序列 / 20 个唯一指标名（含内置 `up`）全部可溯源
  （零既有漂移，注册指标 71 个）。第 67 个脚本 `check_alert_test_series.py` 三段——R1 指标名经
  `yichen_*` 前缀归一化（复用 `check_metric_names.normalize`）命中注册点、`up` 白名单；R2 非 `yichen_*`
  且非白名单判红；R3 自证下限文件 ≥ 2 且均含 `input_series:` 块、序列 ≥ 20、唯一名 ≥ 15、注册指标 ≥ 50；
  解析退化 / 低于下限 exit 2，不可溯源 exit 1；接进 CI 的 docs job 紧随 `check_api_doc_outputs.py`。
  十五段反向验证（V1–V5、V8–V10 红，V6 / V7 正对照绿，V11–V15 exit 2）+ 基线绿 + 复位后绿。
- M175 API 文档里复述的控制台路径守卫输出必须与实跑一致（ADR 0223）：`docs/api.md` 末尾把
  `scripts/check_console_api_paths.py` 的 `[OK]` 输出整段抄进正文（103 处调用 / 103 个「方法 + 路径」 /
  91 个路径 / 104 个操作），下一条 bullet 又复述「契约里有 104 个控制台操作」；前端加删调用、契约增删
  控制台操作后，路径守卫自己会红或输出变了，文档原地不动，任何构建都不会失败。首跑核对整段引用与
  bullet 操作数全部一致（零既有漂移）。第 66 个脚本 `check_api_doc_outputs.py` 两段——R1「当前
  `[OK] …`」整段（去空白与反引号后）等于路径守卫实跑输出整行；R2 bullet「契约里有 N 个控制台操作」
  等于实跑「契约里控制台的 M 个操作」；两个句式各恰好命中 1 次、自证下限调用 ≥ 80 / 方法 + 路径 ≥ 80 /
  路径 ≥ 70 / 契约操作 ≥ 80；依赖脚本返回非 0、输出解析不到或低于下限 exit 2，文案不一致、bullet
  数字不一致或句式命中数不对 exit 1；接进 CI 的 docs job 紧随 `check_api_doc_limits.py`。十五段反向
  验证（V1–V9、V11–V12 红，V10 换行正对照绿，V13 依赖红 / V14 解析退化 / V15 下限 → exit 2）+ 基线绿
  + 复位后绿；其中 V15 首轮抓到脚本下限判断误用元组字典序比较的 bug，已改逐项 `or`。
- M174 API 文档里的限流、请求体与区间 / 分页上限必须与配置和代码常量一致（ADR 0222）：`docs/api.md`
  里的「默认每来源 IP 120 次/分钟」「请求体默认最大 1 MiB」「`YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE`
  （默认 0 关闭）」、趋势「默认近 7 天 / 上限 92 天」（支付与对账两处）、退款明细「最多 200 条」、
  重跑历史「`limit` 默认 20、上限 200」、价目迁移「版本倒序，`limit` 默认 20」，与 `application.yml`
  默认值、`ConsoleSupport` / `ConsoleQueryRepository` 常量、控制器 `@RequestParam(defaultValue)` 与
  `requireRange` 上限是两份独立事实；配置或代码改大改小，文档原地不动，任何构建都不会失败。首跑核对
  8 组 / 11 个数字全部一致（零既有漂移）。第 65 个脚本 `check_api_doc_limits.py` 八段——R1 限流默认、
  R2 请求体默认（按字节支持 B / KiB / MiB 换算）、R3 商户配额默认、R4 支付趋势区间、R5 对账趋势区间、
  R6 退款明细上限、R7 重跑历史分页、R8 价目迁移历史分页；八个文案锚点各恰好命中 1 次、自证下限锚点
  ≥ 8 / 数字 ≥ 10；yml 键、Java 常量或控制器方法解析不到或命中多处 exit 2，数字不一致或锚点数量不对
  exit 1；接进 CI 的 docs job 紧随 `check_alert_annotation_facts.py`。十八段反向验证（V1–V3、V5–V18
  红或 exit 2，V4 1 MiB→1024 KiB 正对照绿）+ 基线绿 + 复位后绿。
- M173 告警注解里的阈值、窗口与持续时间必须与规则一致（ADR 0221）：`deploy/observability/alerts.yml`
  每条告警的 `annotations.summary` / `description` 是值班第一眼看到的话，写着阈值、聚合窗口与持续时间
  （如「超过 15 分钟」「10 分钟内…10 次」「连续 26 小时」「默认超时 60 秒的 5 倍」），与规则文件 /
  `application.yml` 默认值是两份独立事实；ADR 0218 只守运维文档告警表，`promtool test rules` 只验规则
  语义，改阈值 / `for` / 默认值不会让注解跟着变。首跑核对 16 条告警注解数字与规则 / 配置全部一致
  （零既有漂移：8 条数字 summary / 12 处断言，description 连续时长与默认超时倍数各 1 处）。第 64 个
  脚本 `check_alert_annotation_facts.py` 四段——R1 summary 每个数字按秒等价或数字比对规则窗口 / `for` /
  业务阈值（含 `scalar(记录规则)` 的 `vector(N)`，0 / 1 开关边界不算）；R2 description「连续 X 时长」
  等于 `for`（无 `for` 不得出现）；R3 description「默认超时 A 秒的 B 倍」A 等于
  `yichen.refund.processing-timeout-seconds` 默认值且乘积等于规则阈值；R4 双注解非空 + 自证下限
  （告警 ≥ 14、双注解 ≥ 14、数字 summary ≥ 6、数字断言 ≥ 10、连续时长 ≥ 1、超时倍数 ≥ 1；解析退化
  exit 2、业务不一致 exit 1）；接进 CI 的 docs job 紧随 `check_alert_doc_facts.py`。十七段反向验证
  （V1–V11 红、V12 等价时长正对照绿、V13–V17 exit 2）+ 基线绿 + 复位后绿（16 条告警 / 16 条双注解 /
  8 条数字 summary / 12 处断言）。
- M172 README 的模块依赖表必须与 Maven 模块实际依赖一致（ADR 0220）：README「## 模块」表列着
  5 个模块及「依赖」列，是新人理解「谁依赖谁」的第一张图，与根 `pom.xml` 的 `<modules>`、各模块
  `pom.xml` 的内依赖是两份独立事实；依赖变了表不跟着变构建照常通过，`ArchitectureTest` 只守代码
  分层不读 README。首跑抓到 2 处既有漂移：`yichen-pay-app` 的 `pom.xml` 直接依赖 core、ledger、
  adapter-stripe，README 的「依赖」列只写 `core`，漏了 `ledger` 与 `adapter-stripe`。第 63 个脚本
  `check_module_dependencies.py` 四段——R1 根 pom `<modules>` 与 README 表第一列双向一致且每个模块
  恰好一行；R2 表内每个依赖 token（全名或去 `yichen-pay-` 前缀简称）必须是已知模块且 pom 确实有这条
  非 test scope 的 `io.github.rock` 直接依赖；R3 每条内依赖反向必须在表「依赖」列出现；R4 自证下限
  （模块 ≥ 5、表行 ≥ 5、内依赖边 ≥ 4；根 pom 或表解析为空、模块 pom 缺失、内依赖指向 reactor 之外
  exit 2；业务不一致优先于下限 exit 1）；接进 CI 的 docs job 紧随 `check_toolchain_versions.py`。
  同轮修法：README `yichen-pay-app` 依赖改成 `core、ledger、adapter-stripe`。十五段反向验证
  （V1–V11 红、V12 test 依赖正对照绿、V13–V15 解析退化 exit 2）+ 基线绿 + 复位后绿（5 模块 / 5 行 /
  5 条内依赖边）。
- M171 文档声明的基础工具链版本必须与仓库真实配置一致（ADR 0219）：README、quickstart、code-style
  里手写着「`./mvnw` 固定 X」「JDK N」「JRE N」这类环境声明，与 `.mvn/wrapper/maven-wrapper.properties`、
  根 `pom.xml` 的 `<java.version>`、`Dockerfile` 两阶段基镜像、CI `java-version` / `node-version`、
  `frontend-maven-plugin` 的 `<nodeVersion>` 是两份独立事实；改了一边另一边不会让任何构建失败。
  首跑抓到 3 处既有漂移：M59 依赖升级已把 Maven Wrapper 升到 `3.10.3`（`CHANGELOG.md` M59 条目有
  记录），`README.md:1089`、`docs/quickstart.md:6`、`docs/code-style.md:111` 仍写「固定 3.9.9」；
  JDK 21 与 Node 主版本 22 当前一致但同样没有守卫。第 62 个脚本 `check_toolchain_versions.py` 四段——
  R1 Wrapper `distributionUrl` 解析版本必须等于文档 `./mvnw` / `Maven Wrapper` 旁的「固定 X」；
  R2 根 pom `<java.version>`、Dockerfile 构建阶段 `maven:...-eclipse-temurin-N` 与运行阶段
  `eclipse-temurin:N-jre`、CI `setup-java` 的 `java-version` 互相一致，文档每处「JDK N」等于它、
  README「JRE N」等于运行镜像主版本；R3 `frontend-maven-plugin` 的 `<nodeVersion>` 主版本等于 CI
  `node-version`（console job 直接跑 npm）；R4 自证下限（Wrapper 文档声明 ≥ 3 处、JDK 文档声明
  ≥ 3 处、JRE 文档声明 ≥ 1 处；源配置解析不到或声明不足 exit 2，业务不一致 exit 1）；只扫
  `README.md`、`CONTRIBUTING.md`、`docs/*.md`，`docs/adr/` 与 `CHANGELOG.md` 是历史记录不纳入；
  接进 CI 的 docs job 紧随 `check_alert_doc_facts.py`。同轮修法：三份文档 3.9.9 → 3.10.3。十八段反向
  验证全红 + 基线绿 + 复位后绿（3 处 Wrapper 声明 / JDK 21 / Node 主版本 22）。
- M170 运维文档告警表的触发条件必须与 `alerts.yml` 一致（ADR 0218）：`docs/operations.md`「告警与处置」
  表第二列手写着每条告警的阈值、聚合窗口与持续时间，与规则文件是两份独立事实；ADR 0140 只查告警名
  在表里有一行不看内容，`promtool test rules` 不读文档，ADR 0215 只比面板阈值与告警阈值。改规则
  阈值 / `for` / 窗口后文档可能停在旧口径，任何构建都不会失败。首跑抓到 6 行触发条件漏写持续时间：
  `YichenAppDown`（`for: 2m`）、`YichenOutboxPendingStuck`（`for: 5m`，同时漏 `max_over_time` 的
  5 分钟窗口）、`YichenOutboxDeadBacklog`（`10m`）、`YichenWebhookBacklogAlerting`（`5m`）、
  `YichenRefundProcessingStuck`（`10m`）、`YichenReconciliationTicketsOpen`（`10m`）。第 61 个脚本
  `check_alert_doc_facts.py` 五段——R1 展开记录规则后 expr 的每个 `[N单位]` 窗口必须出现在文档该行
  （中文「10 分钟」与 `10m` 都认，按秒比较）；R2 有 `for` 必须恰好声明一次「持续 X」且按秒相等，
  无 `for` 禁止声明；R3 业务阈值（`> N` / `>= N` / `== N` 等，0 / 1 是开关边界不算）与
  `> scalar(记录规则)` 的 `vector(N)` 必须出现，原数字或等价时长均可（86400 写成「24 小时」）；
  R4 每条告警恰好一行、表内不得有规则里没有的告警名；R5 自证下限（告警 ≥ 14、表行 ≥ 14、带 `for`
  ≥ 12、带窗口 ≥ 6、业务阈值 ≥ 6），解析退化 exit 2，业务不一致 exit 1；接进 CI 的 docs job 紧随
  `check_ops_doc_outputs.py`。同轮修法：6 行触发条件补「（持续 …）」。十九段反向验证全红 + 基线绿 +
  复位后绿（16 告警 / 16 行 / 窗口 7 处 / for 13 条 / 阈值 8 个）。
- M169 运维文档里复述的校验脚本输出必须与实跑一致（ADR 0217）：`docs/operations.md` 多处把某个
  `scripts/check_*.py` 的 `[OK]` 输出或「当前实测」数字抄进正文——配置叶子键 / 占位符 / 前缀 / 无默认值
  占位符、compose 变量数与 `${NAME}` 占位符数、默认值比对行、配置键三方一致的叶子数、控制台按钮与状态
  字面量六个计数、脚本登记簿的总数 / job 分布 / 序号区间 / 退役条数。源数据、脚本或 CI 接线一改，脚本
  自己会红、文档不会跟着变，也没有构建会失败。首跑抓到 4 处既有漂移：正文写「yml 共 68 个占位符」实跑
  96（`check_compose_env.py`）；「共 101 个叶子」实跑 102（`check_config_defaults.py`）；登记簿写
  「`docs` job 22 个 + `console` job 37 个」实际 23 + 36（本期新脚本进 docs job 后 24 + 36）；「序号
  25–59 连续」实际现役从 26 起（25 属已退役 `check_status_literals`），新脚本后 26–60。第 60 个脚本
  `check_ops_doc_outputs.py` 八段——R1 配置键 `[OK]` 整段 == `check_config_keys.py` 实跑输出；R2 compose
  变量数与占位符数 == `check_compose_env.py` 第一段输出；R3 贴出的默认值比对行 == 第二段输出；R4 贴出的
  配置键三方一致整段 == `check_config_defaults.py` 输出；R5 按钮状态六个数 == `check_console_button_states.py`
  输出；R6 登记簿九个数 == `check_script_registry.py` 输出 + 它的 `ci_jobs` / `ORDINAL` / `RETIRED` 并反查
  序号连续 / 分布合计 / 点名 / CI 调用数；R7 六个句式各命中恰好一次；R8 自证下限 + 依赖脚本必须返回 0
  （解析退化退出码 2）；接进 CI 的 docs job 紧随 `check_ops_doc_counts.py`。同轮修法：正文 68→96、
  101→102、登记簿分布 24 / 36、序号 26–60；脚本总数 59→60。十六段反向验证全红 + 基线绿 + 复位后绿
  （60 个脚本 / docs 24 + console 36 / 序号 26–60 / 1 条退役）。
- M168 运维文档与告警测试注释里写死的数量必须对得上单一来源（ADR 0216）：`docs/operations.md` 与
  `alerts_test.yml` 文件头里写着一批手抄的「现在有多少」——方法数 / 类数 / task 数 / 默认三态 / cron 与
  fixedDelay 注解数 / 定时配置键数 / 覆盖告警数 / 每条断言数；源码与规则一改不会跟着变、没有构建会失败。
  首跑实测 3 处既有漂移：文档写「`alerts_test.yml`（13 条短 for 规则）」实际 15 条（`alerts.yml` 共 16 条、
  第 16 条 `for: 26h` 的巡检盲区规则在 `alerts_test_long_for.yml`）；文件头写「覆盖全部 14 条告警」实际 15
  条；文件头写「每条至少两个断言：条件未满足时不触发、满足且经过 for 之后触发」，而 `YichenChannelErrors`
  与 `YichenLockTimeouts` 各只有一条「触发」断言、没有「不触发」断言。第 59 个脚本 `check_ops_doc_counts.py`
  八段——R1 方法数与类数 == 去注释后 `@Scheduled` 注解与文件数；R2 task 字面量数 == `jobMetrics.failed("…")`
  不同 task 数且 == 方法数；R3 默认三态四数 == 复用 ADR 0210 `expected_state()` 推导的「跑 4 / 不装配 8 /
  早退 2」；R4 cron 与 fixedDelay 注解数各自对上且和 == 方法数；R5 定时配置键句 == 紧随清单表行数、行键不
  重复、在 yml 有定义、`@Scheduled` 引用的键全部在表里；R6 短 for 规则数 == 该文件不同 `alertname` 数、两测
  试文件并集 == `alerts.yml` 告警集；R7 文件头「覆盖 N 条」「每条至少 M 个断言」== 实际，且每条告警同时有
  `exp_alerts: []` 与触发断言；R8 自证下限 + 七个数字句式各命中恰好一次（0/2 次都判红）；接进 CI 的 docs
  job（紧随 `check_dashboard_facts.py`）。同轮修法：文档 13→15；文件头改「覆盖 15 条告警（第 16 条在
  `alerts_test_long_for.yml`）」「每条至少 2 个断言」；两条告警各补一条 `exp_alerts: []` 断言，`promtool test
  rules` 实跑通过。十七段反向验证全红 + 基线绿 + 复位后绿（14 方法 / 9 类 / 14 task / 16 告警 / 15 条短 for /
  20 个定时键）。
- M167 Grafana 面板里手写的数字、图例与引用必须对得上单一来源（ADR 0215）：面板 JSON 里除了查询表达式，
  还有一层手写的第二事实——标题「应装 14」不跟着 `@Scheduled` 方法数走、标题「10 分钟/1 小时增量」与
  查询窗口 / 记录规则不一致、阈值记录规则 `vector(20)` 改了面板红虚线还停在 20 或颜色反了、`legendFormat`
  的 `{{status}}` 改名后图例渲染成空、`docs/operations.md` 与告警注释里 `面板「…」` 的标题不存在、
  重复 panel id / title / 重叠格子 / 空 expr 的 target；写错都不让任何构建失败。第 58 个脚本
  `check_dashboard_facts.py` 七段——R1 标题计数（「应装 N」== 去注释后 `@Scheduled` 方法数 14；
  「N 分钟/小时增量」== target 与展开记录规则后的全部查询窗口）、R2 阈值配色（有数字阈值步骤的面板
  按序列名唯一关联告警：`> scalar(记录规则)` 取 `vector(N)` 且 red；`> N` / `== N` 取 `N+1`，`>`
  red、`==` green）、R3 图例模板（`legendFormat` 的 `{{label}}` 必须在查询结果可用标签集里：`by` 只
  保留列出的、`without` 从注册 tag 减，否则注册 tag 并集 + 抓取标签，tag 复用
  `check_metric_labels.registered_tags()`）、R4 面板名引用、R5 文档「面板上色的 N」命中面板阈值集合、
  R6 结构（panel id / title / refId 唯一，expr 与 datasource.uid 非空，gridPos 不重叠）、R7 自证下限；
  接进 CI 的 `docs` job（紧随 `check_metrics_dictionary.py`）。首跑零既有漂移；十四段反向验证全红 +
  基线绿 + 复位后绿（11 面板 / 14 方法 / 3 个阈值面板 / 7 个 legend target / 8 个占位符 / 4 处面板名
  引用 / 1 处阈值上色句）。
- M166 运维文档的指标字典必须覆盖全部注册指标、类型与注册点一致、不残留旧行（ADR 0214）：ADR 0141 / 0154 / 0213
  守的都是引用侧，反过来「字典是不是注册点的完整镜像」没人看——漏列、类型列写反（Counter/Gauge 互换，`rate()`
  用在 Gauge 上）、改名后残留旧行都是静默的。首跑实测缺 **9 个**注册指标：`past_due_*` 5 个（ADR 0039）、
  `yichen_payments_late_callbacks`（ADR 0083）、`yichen_payments_recover_enabled` 与
  `yichen_billing_charge_unknown_enabled`（两条悬置告警的启用门，告警 expr 里就写着它、字典里查不到）、
  `yichen_scheduled_enabled`（ADR 0210 只在 prose 提过、没有带类型的一行）。第 57 个脚本
  `check_metrics_dictionary.py` 与 ADR 0201 配置参考表同形做观测侧对偶：R1 每个注册指标（builder 归一化）在
  指标表至少一行、R2 每行类型词等于注册 builder 类型、R3 每行归一化后命中注册点、R4 Counter 行以 `_total`
  结尾且 Gauge 行不得以 `_total` 结尾；文档行只认「首列反引号 `yichen_...`、次列类型词」形态（`{...}` 含
  `|` 不切单元格），缺行报错直接带注册处 `description`；自证下限（注册 ≥ 60 / 行 ≥ 55 / 覆盖 ≥ 60），注册侧
  解析不到下限退出码 2（ADR 0165）。接进 CI 的 `docs` job（紧挨 `check_metric_label_values.py`）。已修指标
  字典补 9 行；九段反向验证全红（删行、类型写反、残留旧名、Counter 缺 `_total`、Gauge 多 `_total`、代码新增
  指标不补文档、代码改类型、代码改名、注册侧解析退化到退出码 2）。
- M165 告警 / 面板 / 告警测试 / 指标字典里写死的 label 取值必须能溯源到代码取值域（ADR 0213）：ADR 0154 守住了
  label 名（`{state="DEAD"}` 当场红），label 值没人看——PromQL 对不存在的取值只返回空集不报错：`alerts.yml` 的
  `yichen_outbox_events{status="DEAD"} > 50` 在状态改名后永不响、面板 `yichen_payments_total{result="succeeded"}`
  改名后永远空白；`alerts_test.yml` 喂的是手写的同一套值，规则与测试一起写错时语义测试反而把错误钉死；指标字典
  写出来的取值也没人核对。实测 1 处漂移：`PayMetrics` 的 `counter(registry, "closed")` 在指标字典漏列，已补一行
  `yichen_payments_total{result="closed"}`。第 56 个脚本 `check_metric_label_values.py` 按 (指标, label) 找代码
  取值域（`result` ← `PayMetrics` 的 `counter/refundCounter(registry, "…")` 实参、Outbox `status` ←
  `OUTBOX_STATUSES`、工单 `status` ← `ReconTicketStatus`、`zone`/`target` ← `LockScope` 字段且成对写时校验是
  一组合法组合、`provider` ← 各 `provider()` 返回字面量、`task` ← `jobMetrics.failed("…")`、`job` ←
  `prometheus.yml` 的 `job_name`），扫 `alerts.yml` / 两个告警测试 / 面板 expr 与 `docs/operations.md` 指标字典
  （`label="v1|v2"` 按 `|` 拆值）；四组穷举域（支付/退款 `result`、Outbox/工单 `status`）双向一致，其余只查
  文档值不越界；未登记取值域直接红；`exp_labels` 不重复查（promtool 强一致于 `input_series`）；三项自证下限 +
  域解析为空即退出码 2（ADR 0165）。接进 CI 的 `docs` job（紧挨 `check_metric_labels.py`）。十三段反向验证全红
  （9 段越界/漏列、1 段未登记域、1 段域解析为空、2 段解析退化到退出码 2）。
- M164 README 的示例必须与 quickstart 同源并命中契约（ADR 0212）：ADR 0211 把 `docs/quickstart.md` 的示例钉到契约与
  yml 上并明写「README 暂不纳入」，而 README 才是 GitHub 第一页，它上面四个事实没人核对：演示流程代码块是
  quickstart「演示请求」块的逐字复制第二份（**M163 只改了 quickstart 的 3 处 `<id>`，README 那 3 处没动**——实测两份
  15 行块只差这 3 行）、README 自己那条 `curl localhost:8080/api/payments/PO-xxx`、带路径的 `localhost:8080` 8 处、
  24 个 `YICHEN_*` / `STRIPE_*` ENV 名（写错一个字母是静默的：Spring 对未知环境变量不报错不告警，读配置取默认值）。
  第 55 个脚本 `check_readme_examples.py` 五段：R1 同源（两侧含「# 1. 创建支付」的 fenced bash 块逐行相同、各恰好
  1 块）、R2 README 全文 curl 的 `/api` 路径命中契约（`{x}` 段允许同名占位符 `<x>` 或具体样例值 `PO-xxx`）、R3 内联
  body 键是 `properties` 子集且 `required` 不缺、R4 带路径的 `localhost:PORT` == `server.port`、R5 ENV 名必须在 yml
  有 `${ENV:...}`；另加五项自证下限（ADR 0165）；契约解析与 curl 折行复用 `check_quickstart_contract`（ADR 0211）。
  接进 CI 的 `docs` job（与 `check_quickstart_contract.py` 相邻，需 PyYAML、排在「安装依赖」之后）。十二段反向验证全红
  （占位符改回 `<id>`、body 加键、body 删必填、路径写错、占位符改名、方法改 GET、端口改 9090、加假 ENV、只动
  quickstart 一行、删演示块标记、`localhost` 写坏、ENV 前缀全改名致解析退化为退出码 2）。已修 README 演示流程 3 处
  `<id>` → `<orderNo>` 并加一句「`<orderNo>` 是第 1 步响应里的支付单号」。
- M163 quickstart 的示例必须命中契约（ADR 0211）：`docs/quickstart.md` 是新人第一份文档，却同时手写了
  四个事实的第二份——示例 `curl` 的「方法 + 路径」、内联 JSON body 的字段、「常用配置」表 13 行的默认值、
  示例里的端口——而现有守卫一个都不看它（ADR 0181 守 `docs/api.md`、0182 守 `scripts/e2e.sh`、
  0152 守控制台请求体、0201 守 `docs/operations.md`、0202 守的是 context-path 不是端口）。失败方向都是
  读者侧才炸：契约把 `amountMinor` 改名（ADR 0152 在控制台侧就发生过），示例照旧，读者第一次 `curl`
  拿到 400 却看不出缺哪个字段；yml 调了默认值，表里还是旧数。`mkdocs build --strict` 只查链接与语法，
  示例里的字段名对它完全合法。实测：`/api` 请求 4 个全部命中契约、内联 body 2 处与契约逐字一致、
  配置表 13 行值与 yml 的 `def` 全一致、带路径的 `localhost:8080` 6 处等于 `server.port`；
  **唯一真实漂移是路径占位符写 `<id>`（3 处）、契约是 `{orderNo}`**，与 ADR 0161「路径变量按业务对象
  命名」不合。决策五段：R1 端点（只认 `/api` 前缀，`{x}` 与 `<x>` 都算一格占位）、R2 占位符名必须与契约
  同位置的路径变量名相同、R3 内联 body 的键集合是 `requestBody` schema 的 `properties` 子集且 `required`
  一个不缺（JSON 解析失败按 FAIL 不静默跳过）、R4 配置表每行 ENV 在 `application.yml` 有 `${ENV:def}` 且
  文档默认值等于 `def`（单独承认 `空` = 空串、`同 X` = 引用形态）、R5 带路径的 `localhost:PORT` 等于
  `server.port`；另加五项自证下限（`/api` ≥ 4、body ≥ 2、占位符 ≥ 3、配置行 ≥ 10、带路径端口 ≥ 3）。
  第 54 个脚本 `check_quickstart_contract.py` 接进 CI 的 `docs` job（与 `check_api_doc_contract.py` 同 job，
  都需要 PyYAML，必须排在「安装依赖」之后）。十段反向验证全红（路径改错、方法改错、占位符改回 `<id>`、
  body 加键、body 删必填、配置默认值写错、配置表加假 ENV、端口改 9090、删空 `/api` 示例、解析器正则
  改坏），并抓出两处判据错：① 下限检查写在 problems 之前，把「路径改错」「方法改错」的业务缺口吞成
  退出码 2，改成 problems 优先；② 「这条 curl 没有 URL」原是脚本正则坏了，不该算文档写错，改成计入
  `unparsed` 落进下限（ADR 0165 的原意）。已修 quickstart 的 3 处 `<id>` → `<orderNo>`，并加一句
  「填第 1 步返回的支付单号」。
- M162 定时任务的启用矩阵必须可见（ADR 0210）：M160 给 14 个 `@Scheduled` 方法补了「每轮失败计数」，
  但那只覆盖「跑了之后失败」。「压根没跑」还有两条通道全无指标——**不装配**（类上
  `@ConditionalOnProperty` 开关默认 false → bean 不存在，`yichen.scheduled.failures` 连序列都没有）与
  **装了早退**（bean 在，方法体第一句 `if (!props.isEnabled()) return;` → 失败恒 0，与「跑得很顺」无法
  区分）。PromQL 对不存在的序列返回空集、不报错，于是「默认部署 14 个任务里只有 4 个真的在跑」在告警
  与面板上都看不见——而默认不跑的恰好是账本巡检、日终对账、订阅扣款、悬置回查四条钱/账。决策五条：
  ① 统一 Gauge `yichen.scheduled.enabled{task}`（1 会跑 / 0 装了早退 / 序列缺失＝未装配），14 处注册，
  2 处传真实开关（`ledger-integrity`、`webhook-delivery`）、12 处传 `true`；不新增 `installed` 指标
  （`count()` 是装配数、`sum()` 是启用数），也不把 `@ConditionalOnProperty` 改成方法体早退（会把 bean
  从「不存在」变成「存在但空转」，改的是运行行为）；② 面板第 11 项「定时任务：装配 / 启用（应装 14）」
  两条 query、不带阈值配色（装配 6 / 启用 4 是默认部署的正常值，红线只会教人忽略）；③
  `ScheduledJobRegistryIntegrationTest` 三例锁死默认矩阵（装配 6、跑 4、早退 2、8 个无序列、
  `count=6` / `sum=4`）；④ 运维文档 task 表加「默认」列三态（跑 / 不装配 / 早退）+ 五个开关键的 ENV；
  ⑤ 新增第 53 个脚本 `check_scheduled_registry.py` 七段（failed 与 enabled 双向相等、文档 ↔ 代码 task
  名双向、文档三态 == 代码推导、非「跑」必须写键且键在 yml 有定义、面板 target ≥ 2、Gauge 名字面量、
  自证下限），解析器复用 `check_timing_config.yml_leaves()`。九段反向验证全红，**第一轮还抓出三处脚本
  自身的判据错**：「解析下限」把 R1 的业务缺口吞成退出码 2；R4 的「默认值不为 true」不可达（R3 已隐含）；
  R5 按整份文本计数被自己 description 里的 PromQL 骗过、改成只数 `targets[].expr` 后又被 `…_enabled_typo`
  的子串命中骗过——加标识符边界并改成「target ≥ 2」才真的红。基线绿、恢复后绿
  （14 个 task / 跑 4 + 不装配 8 + 早退 2 / 5 个开关键 / 文档 14 行 / 面板 11 项）。
- M161 校验脚本的登记簿必须完整（ADR 0209）：51 个 `scripts/check_*.py` 是这个仓库唯一的质量基础设施，
  但「谁设计的、在哪跑、序号是几、一共几个」没有单一登记簿。实测三处已漂：`check_page_items_contract.py`
  的 docstring 写「（ADR 0188）」而 0188 正文一次没写它的名字；ADR 0198 / 0199 写「进 CI 的 `test` job」，
  实际两个都在 `console` job——按文档去 `test` 的日志里找永远找不到，最自然的结论是「它没跑」；
  `docs/operations.md` 的总数停在 50。序号「第 N 个脚本」还是这堆脚本的隐式主键，加脚本不写、删脚本
  不改都没有东西会红。新增第 52 个脚本 `check_script_registry.py` 七段：引入 ADR 点名（docstring **首个**
  `ADR NNNN` 指向的正文必须点名该脚本，取任意等于废掉守卫；删掉首个编号只会把依据挪到下一篇，仍红）、
  CI 恰好一次并解析所在 job、ADR 编号存在、文档同行 job 声明等于实测、现在时总数等于脚本总数、
  序号两两不同且 max 等于总数（退役走 `RETIRED` 双向登记，`check_status_literals` → `check_column_domains`
  是 ADR 0175 的改名）、自证下限。修现状 4 处，八段反向验证全红、基线绿、恢复后绿
  （52 个脚本 / `docs` 16 + `console` 36 / 点名 52/52 / 序号 25–52）。
- M160 定时任务的每轮失败必须被计数（ADR 0208）：14 个 `@Scheduled` 方法（9 个类）全部写成
  `try { runOnce(); } catch (RuntimeException ex) { log.warn(…); }`。吞异常是对的（一个任务崩一次不能带倒
  其它任务，ADR 0163），但失败本身没有任何出口——日志走 stdout 会被宿主机轮转，`up` 与
  `/actuator/health` 都还是绿的，`alerts.yml` 的 15 条告警没有一条盯「任务没跑成」，三个指标类也没有
  任务级失败计数。后果按任务分并不均匀，其中四条是钱/账：`ledger-integrity` 失败＝账本可能已经不平、
  `alerting` 停在上一轮的值；`reconciliation` 失败＝前一业务日没对账，「差异数为 0」与「压根没跑」
  在面板上长得一样；`billing-charge` / `charge-resolve` 失败＝账单没扣、未知扣款没收口；`webhook-backlog`
  失败更是「告警的检查器自己死了」。决策三条：① 新增 `ScheduledJobMetrics`，`yichen.scheduled.failures{task}`
  记每轮失败，14 处 `catch` 各加一行计数，任务名逐条手写两两不同；标签用 `task` 不用 `job`（`job` 是
  Prometheus 抓取标签，label 守卫按外部白名单跳过）；② 告警 `YichenScheduledJobFailures`
  （`increase(…[1h]) > 0`、`for 1m`）+ 面板第 10 项「定时任务失败（1 小时增量）」+ promtool 语义测试；
  ③ 新增第 51 个脚本 `check_scheduled_failures.py` 五段（逐方法恰好一次计数、名字唯一、注册点、
  告警接线、自证计数），解析器复用 `check_schedule_zone.py`。不改调度基础设施：给 `ThreadPoolTaskScheduler`
  装 `ErrorHandler` 覆盖不到任务名，只能从栈里找 `ScheduledMethodRunnable` 的上一帧，比 14 行显式代码更脆。
  九段反向验证全红，基线 14 个方法 / 9 个文件 / 14 个任务名
- M159 控制台按钮的可见状态集合必须等于状态机迁移的源集合（ADR 0207）：状态域有五处呈现，前四处各有
  守卫（建表 `CHECK` ADR 0174/0175、后端 `ALLOWED` 白名单 ADR 0164、契约 enum ADR 0168、控制台状态标签
  ADR 0155），**第五处是按钮的 `v-if`**——「这个状态能不能做这个动作」的运营入口，由前端独立决定，与后端
  白名单是同一份事实的两次手写，而没有任何东西比对。两个方向都不会红：前端多给一个状态 → 运营点了按钮、
  后端 400（用户看到报错、运维以为是数据坏了，e2e 只点「应该能点」的那一行）；前端少给一个状态 → 该状态
  的行上根本没有按钮，**没有错误、没有日志**，运营会以为「这个状态就是不能做这件事」（`InvoiceStatus.DRAFT`
  的作废按钮漏写 `DRAFT` 时草稿账单永远作废不掉，而 `InvoiceListView.spec.ts` 的用例只断言 `PAID` 没有
  按钮）。本期首跑没有已存在的漂移（14 个状态推进按钮与 13 条人工迁移逐一相等），价值在让下一次「只改
  一边」必须红。修法：新增第 50 个脚本 `check_console_button_states.py` 五段——正向（每个状态推进按钮的
  可见集合必须是该迁移源集合的子集）、完备（同一 `(枚举, 目标)` 的按钮可见集合**并集等于**源集合）、值域
  （每处 `.status === 'X'` / `!== 'X'` 的 `X` 必须落在已登记状态域里，拼错一个字母 `v-if` 恒假、按钮永不
  出现）、显式登记（可见条件里出现 `.status` 的按钮要么进 `HANDLERS`、要么进 `NOT_TRANSITIONS` 逐条写
  理由）、反证（登记表每条必须命中真实按钮、`MANUAL` 每条必须被 `HANDLERS` 覆盖且真的在后端 `ALLOWED`
  里）；数据来源沿用 `check_state_machine_doc.backend_allowed()` 与 `check_status_labels.load_domains()`，
  不新增词表。九段反向验证全红（账单作废漏 `DRAFT`、结算确认多给 `PAID`、归档按钮换成未登记 handler、
  `PAUSED` 拼成 `PAUSE`、死信重试 `v-if` 改成 `false`、清空豁免理由、`MANUAL` 删一条被引用的迁移、
  `MANUAL` 塞一条不存在的迁移、`MIN_LITERALS` 抬到 999），基线绿、恢复后绿（154 个按钮 / 14 个状态推进
  按钮 / 13 条人工迁移 / 14 个不动状态按钮 / 54 处状态字面量 / 23 个已登记状态域）。
- M158 里程碑表与 README Roadmap 必须双向一致、表格行必须按编号升序（ADR 0206）：同一批里程碑有两份人工
  维护的呈现——`AGENTS.md` 的「项目规划」表与 `README.md` 的 Roadmap，表下面还写着「README 中的 Roadmap 与本表
  保持一致」，但这条规则只是声明、没有守卫。实测两侧差一期：**M147「控制台每个写入口都必须留痕」只写进了
  AGENTS 表，README Roadmap 没有这一行**，对外读者按 README 读项目会把这一期当成没做；AGENTS 表尾连续三期
  插入位置前移，形成 `M154 → M157 → M156 → M155` 的逆序；表行内 87 处 `ADR NNNN` 引用没有任何脚本核对是否
  指向存在的 ADR（ADR 0150 只扫 ADR 目录内的正文）。修法：README 补 M147 行、AGENTS 表尾三行按编号升序重排；
  新增第 49 个脚本 `check_milestone_tables.py` 六段（双向覆盖、编号连续、行序升序、ADR 溯源、CHANGELOG
  覆盖最近 30 期、自证计数）。八段反向验证全红（删 README 的 M147、删 AGENTS 的 M147 行、表尾换回逆序、
  表行引用 ADR 0999、README 引用 ADR 0998、删 CHANGELOG 的 M157 条目、AGENTS 写重复编号、
  `MIN_AGENTS_ROWS` 抬到 500）。
- M157 控制台写入口必须按登录商户收口、归属判定只有一处（ADR 0205）：控制台有四道防线各有分工——谁能进
  （ADR 0204）、读到哪些商户（ADR 0196）、动手后有没有留痕（ADR 0195），而「写入口进来之后改的是不是自己
  商户的数据」此前没有任何静态检查。失败方向：新增 `AUTH` 档写端点忘了传 `scope`，商户能改他商户的订阅、
  账单、结算、套餐，而构建全绿（集成测试几乎都跑管理员账号，`tenantScope` 返回 `null` 时切不切片结果一样）。
  现有 26 个需归属的 `AUTH` 写入口里 24 个走 `ConsoleSupport.tenantScope`，2 个走 `ConsoleMerchantController`
  私有的 `requireKeyOwner`——后者是 `tenantScope` 的重复实现，且让「非管理员账号未绑定商户」在轮换密钥时得到
  404「API Key 不存在」、在取消订阅时得到 403「账号未绑定商户」，同一账号问题两种答案（ADR 0193 只收敛了
  `requireMerchant`）。修法：`requireKeyOwner` 搬进 `ConsoleSupport` 改名 `requireOwnedApiKey`，内部只经
  `tenantScope(user)`：管理员（`scope == null`）放行、商户只能动自己商户的资源、越权抛 `NoSuchElementException`
  → 404（与不存在不可区分，不泄露存在性）、未绑商户统一 403；新增第 48 个脚本 `check_console_write_scope.py`
  六段（归属覆盖、反向成对、切片被消费、单点实现、越权出口 404、自证计数），解析器 import 复用租户切片守卫
  的 `read_endpoints` / `read_matchers` / `gate_of`；新增 `ConsoleWriteScopeIntegrationTest` 三例（商户 A 轮换
  商户 B 的密钥 404、管理员轮换任意商户密钥 200、未绑商户账号 403）。八段静态反验全红 + 运行时反验红一例
  （越权判定改成直接 `return` 时，商户 A 轮换他商户密钥成功返回 200 与新密钥）。
- M156 控制台写入口必须自己有一条门禁、兜底只承载读（ADR 0204）：`ConsoleSecurityConfig` 末尾原来是一条
  `/api/console/**` → `authenticated()` 的 catch-all，语义是「控制台下没被上文命中的路径，登录就能访问」。
  对读接口这是正确默认值（商户范围由 `ConsoleSupport.tenantScope` 切片，ADR 0196 成对检查），对**写接口**是最坏
  默认值：新增写端点忘了写 matcher 就自动对**所有登录用户**开放、构建全绿。实测 47 个写端点（45 POST + 1 DELETE
  + 1 PUT）里 10 个没有自己的门禁、只靠这条兜底（`auth/logout`、`payments/{orderNo}/recover`、套餐四件、结算确认 +
  单份出单 + 单批快照、`webhook/deliveries/{id}/retry`），它们恰好都该对商户开放所以没人抱怨；另 12 个被「精确
  `authenticated`」与宽 `/api/console/billing/**` 的 `hasRole` 双重覆盖，语义完全由声明顺序决定（宽规则上移一行，
  这 10 个商户自助动作立刻变 403 而所有脚本仍绿）。修法：兜底拆成 `requestMatchers(HttpMethod.GET, "/api/console/**")
  .authenticated()` + `HEAD` 同档 + `requestMatchers("/api/console/**").denyAll()`，失败方向从「静默开放」翻成 403；
  10 个写端点补显式 matcher 并注释为何对商户开放；新增第 47 个脚本 `check_console_write_guard.py` 六段（显式门禁、
  公开写端点恰好一条、兜底结构、写 matcher 必活、**精确度优先**、自证计数），解析器 import 复用
  `check_console_tenant_scope` 的四个函数；`check_console_tenant_scope.py` 的 R3 把 `HEAD` 视同 `GET`；
  新增 `ConsoleWriteGuardIntegrationTest` 三例（PATCH / DELETE 只读路径得到 403 而非 405、读接口仍登录可见、
  商户仍可建本商户套餐 201）。
- M155 契约声明的拒绝响应必须覆盖真实出口（ADR 0203）：ADR 0191 的 R6 只要求「声明了 `ApiKeyAuth` 的操作」
  声明 429 / 413，但 `RequestBodyLimitFilter` 对所有路径生效（`shouldNotFilter` 只判 `maxBytes <= 0`），
  `ConsoleLoginAttemptLimiter` 覆盖的登录端点又不在 `ApiPaths.PROTECTED` 里。实测缺口：带请求体的 38 个操作里
  27 个没声明 413（控制台 27 个写操作 + 公开的通知回调）、`POST /api/console/auth/login` 缺 429、10 个最核心的
  开放 API（创建支付 / 查支付 / 退款 / 关单 / 对账三件 / 调试回款）声明了 429 却没声明 401——契约看不出要带
  `X-API-Key`；补前 136 个操作里 413 声明 11、401 声明 124，构建全绿。
  修法：`docs/openapi.yaml` 补 76 行全部 `$ref` 既有组件（401 ×10 → `Unauthorized`、413 ×27 → `PayloadTooLarge`、
  429 ×1 → `RateLimited`），补后 413 = 38 / 429 = 32 / 401 = 134 缺口归零（只改可发现性，不改运行时行为）；
  新增第 46 个脚本 `check_reject_coverage.py` 六段——带请求体必须 413（反向：声明 413 必须真带 body）、`PROTECTED`
  内必须 429 + 登录端点必须 429 + `RateLimited` 带 `Retry-After`（反向：429 只能在 `PROTECTED` 或登录端点）、
  声明 `ApiKeyAuth` 必须 401、413 / 429 / 401 的出口清单与真实文件**双向**比对、三个组件 `$ref` `ErrorResponse`、
  自证计数（带 body ≥ 35 / `ApiKeyAuth` ≥ 30 / 413 ≥ 35 / 429 ≥ 30 / 401 ≥ 120 / 出口文件 ≥ 7）。出口判据只认
  `setStatus(...)` / `status(HttpStatus.X)` / `SC_UNAUTHORIZED` / `sendError(...)` 四种真的写出状态的形态——
  `StatusMessages` 是「状态码 → 中文文案」的集中兜底类（ADR 0191），按「出现码值」判定会把整张文案表扫成出口。
  ADR 0191 的 R6 保留为历史守卫（新判据的超集）。十段反向验证全红（删 payments 的 413 / 401、给无 body 的 GET
  加 413、删登录 429、给控制台 GET 加 429、删 `Retry-After`、控制器里自己 `setStatus(413)`、清单删掉
  `ApiExceptionHandler`、改坏 `PayloadTooLarge` 的 `$ref`、`MIN_401` 抬到 500），基线绿、恢复后绿。
- M154 请求路径口径单一来源（ADR 0202）：`getRequestURI()` 返回**含 context-path** 的完整路径，而 Spring Security
  的 `requestMatchers` 匹配 servletPath 域；四个自研过滤器五处判定（`ApiKeyFilter` 两处、`RateLimitFilter`、
  `MerchantRateLimitFilter`、`ActuatorSecurityFilter`）全用前者，而 `server.servlet.context-path` 从来没在 yml 写过
  （恒为空），两个口径今天同值纯属巧合。一旦应用挂到 `/pay` 下：`ApiPaths.matches` 判不中 → `shouldNotFilter` 返回
  `true` → **过滤器整个跳过**，而 `ConsoleSecurityConfig` 尾部是 `anyRequest().permitAll()`（`/api/**` 本就不在
  Security 管辖）、Actuator 非 health 全靠 `ActuatorSecurityFilter`，于是开放 API 鉴权、IP 限流、商户配额、运维密钥
  保护**同时静默关闭**。实测（真实容器 + `context-path=/pay`）：`/pay/api/payments` 无 Key 从 401 变 **404**（看起来
  就是「这单不存在」）、`/pay/actuator/prometheus` 无密钥从 401 变 **200**（含商户维度指标对外可读），构建全绿。
  修法：新增 `RequestPaths`（`path` / `relative` / `normalize`）作唯一剥离点，按**路径段**剥（`/payment/api` 不被
  `/pay` 剥掉）、去重复斜杠与尾斜杠、不带前缀时原样返回「宁可 401/404 也不错放」，不用 `getServletPath()`
  （返回值取决于容器对 `DispatcherServlet` 的映射）；yml 显式声明 `server.servlet.context-path: ${YICHEN_CONTEXT_PATH:}`
  （默认空，只把键「看见」）；五处判定全部改走 `RequestPaths.path(request)`；新增第 45 个脚本
  `check_context_path.py` 六段（口径单一 / yml 声明且默认空 / 四个部署工件 == context-path + base-path + `/health`|`/prometheus` /
  `getContextPath()` 只在 `RequestPaths` / `isHealth` 实参同源 / 自证计数）；八段反向验证全红，
  `RequestPathsTest` 6 例 + `ContextPathScopeIntegrationTest` 5 例。
- M153 配置键必须在 yml 有定义、默认值两侧一致（ADR 0201）：配置守卫一直只做一个方向——ADR 0143 的
  `check_config_keys.py` docstring 明写「只做 yml → 代码」，ADR 0144 的窄化反向只收**没写默认值**的占位符
  （那种缺键会让启动就崩），`${yichen.x:默认值}` 完全豁免。豁免下积累：yml 里 71 个 `yichen.*` 叶子键、
  Java 读 63 个键，**16 个键只活在注解默认值里、yml 根本没有那一行**，其中 6 个已被
  `docs/operations.md` / `docs/api.md` / `docs/state-machine.md` 当成可配置项写出来（扣款重试阶梯、逾期宽限、
  试用宽限、悬置回查开关、结算差异闸门、运营总览人工窗口）。文档承诺「可以调」而载体没有那一行，运维凭记忆
  新增时层级写错（`billing.charge-retry-delays-days`）Spring 对未知键不报错——键安静躺着、任务仍按注解默认值
  跑，日志、指标、健康检查全绿，「改了配置没生效」没有可见信号。修法：yml 补齐 16 个键（值 == 原注解默认值，
  按 `billing.charge` / `billing.past-due` / `payment.recover` / `settlement` / `console.overview` 归段）；
  `docs/operations.md` 新增「配置参考」整章（87 个 `yichen.*` 键逐键列默认值与说明，是 ADR 0163 定时任务清单
  的超集）；新增第 44 个脚本 `check_config_defaults.py` 六段（键在 yml 有定义 / 注解与 yml 默认值逐键一致、
  同一键多处不同默认值也报红 / 文档覆盖 / 文档取值 / 表无死键 / 自证计数）；九段反向验证全红。
- M152 定时任务触发时区单一来源（ADR 0200）：14 个 `@Scheduled` = 10 个 `cron` + 4 个 `fixedDelayString`，
  `cron` 取 JVM 默认时区，而镜像 `eclipse-temurin:21-jre`（Ubuntu）默认 `TZ=UTC`、`Dockerfile` 无 `ENV TZ`。
  实测 3 个 cron 完全没写 `zone`，正好是最重的三个：`ReconciliationScheduler`（`0 30 1 * * ?` 对前一业务日
  对账）、`LedgerIntegrityMonitor`（`0 40 4 * * ?` 全账试算平衡）、`AuditLogRetentionJob`（`0 30 3 * * ?`
  批量删超期审计）——在容器里按 UTC 触发，换算北京时间 09:30 / 12:40 / 11:30，全落在营业时段：对账与回调、
  退款重放争同一批行锁，全表巡检白天借走 IO 与连接池，审计批量 `DELETE` 与审计写入互斥。`ReconciliationScheduler`
  更是同一个类里两套时区：构造器注入 `yichen.reconciliation.zone` 算业务日（算得对），`@Scheduled` 却没有
  zone。另 7 个有 zone 但散在两个键（`yichen.billing.zone` ×6、`yichen.payment.zone` ×1）。构建全绿的四个原因：
  `@Scheduled` 在测试里不真触发（直接调 `runOnce()`）、本机 macOS 是 `Asia/Shanghai` 看不出差别、
  ADR 0163 只守「yml 有键 + 默认值一致 + 文档覆盖」从不看 `zone`、ADR 0143 只认「多了键」不认「少属性」。
  修法：yml 新增 `yichen.schedule.zone`（`${YICHEN_SCHEDULE_ZONE:Asia/Shanghai}`）作为触发时区单一来源，
  10 个 cron 注解的 `zone` **逐字**统一（非空挡不住「写了另一个键」），4 个 `fixedDelayString` 任务明确不带
  zone（相对间隔与时区无关），`Dockerfile` 加 `ENV TZ=Asia/Shanghai` 兜底，**删掉失去读者的
  `yichen.payment.zone`**——触发时区（任务何时跑）与业务时区（一笔钱算哪一天）是两件事，今天同值是巧合，
  混用后将来业务改 UTC 结算就只能二选一；**不给 compose app 加 `TZ`**（ADR 0145 要求 compose 每个变量都能在
  yml 找到 `${NAME}` 占位符，`TZ` 是 JVM 级变量不该进 Spring 配置，`Dockerfile ENV` 自然进容器环境）。
  新增第 43 个脚本 `check_schedule_zone.py` 六段——R1 cron 必带且逐字等于该字面量、R2 yml 声明且默认值一致、
  R3 `ENV TZ` 与 R2 同值、R4 固定间隔不得带 zone、R5 `app/src/main` 不得出现**空参**的 `ZoneId.systemDefault()` /
  `TimeZone.getDefault()` / `LocalDate.now()` / `LocalTime.now()` / `LocalDateTime.now()` / `new Date()`
  （带参的 `LocalDate.now(zone)` 是正确写法，控制台两处就是这么写的）、R6 自证计数（cron ≥ 9、fixed ≥ 3、
  文件 ≥ 5）。配套 `ScheduleZoneTest` 五例遍历 `target/classes` 下全部已编译类反射读 `@Scheduled`——第一版用
  `ClassPathScanningCandidateComponentProvider` 只扫到 6 个任务里的 2 个 cron，计数断言当场拦下，这就是 R6
  存在的理由。取舍：不用 `spring.task.scheduling.time-zone`（只作用于自建 `ThreadPoolTaskScheduler`，
  与注解 `zone` 并存时谁生效要看有没有自定义 `TaskScheduler` Bean）、不把 cron 集中到一类、不改业务时区语义、
  不引入 `TimeZone.setDefault()`。已知限制：脚本只静态核对，时区真生效靠 `docker run ... date` 手工核对（不进 CI）；
  `ZoneOffset` / `OffsetDateTime` 显式偏移不在 R5 范围；渠道按 UTC 出账单属适配器自身口径；三个业务时区键
  允许分别设置。八段反向验证全红（对账调度删 zone、计费改回 `yichen.billing.zone`、yml 默认值改 UTC、
  删 yml 声明、`ENV TZ` 改 UTC、给固定间隔写 zone、插一句空参 `LocalDate.now()`、`MIN_CRON` 抬到 500）
- M151 Actuator 对外路径单一来源（ADR 0199）：`/actuator` 前缀硬编码九处（安全三处、部署四处、文档两处），
  而 `application.yml` 从来没写过 `management.endpoints.web.base-path`。运维加一行 `base-path: /manage` 会
  同时静默失效：`ActuatorSecurityFilter` 判 `startsWith("/actuator/")` 不命中 → 含商户维度指标的
  `/manage/prometheus` 绕过运维密钥；该路径不在后端前缀里 → 被 SPA 回退成 `index.html`（200 + HTML）；
  compose healthcheck 与 `smoke.sh` 打 404 → unhealthy；Prometheus 抓 404 → `up == 0` 误报。
  修法：yml 显式声明 `base-path: ${YICHEN_ACTUATOR_BASE_PATH:/actuator}`，新增 `ActuatorPaths`
  （`base/health/isHealth/matches/spaPrefix`，按路径段匹配），`ActuatorSecurityFilter`、
  `ConsoleSecurityConfig`、`SpaFallbackResourceResolver`、`ConsoleWebConfig` 全部改派生；历史默认前缀
  `actuator/` 永远算后端路径，旧地址保持 404（不会变成 200 首页）；部署四处保持字面量，由第 42 个脚本
  `check_actuator_path.py` 六段守一致性。连带修掉 `check_console_tenant_scope.py` 与
  `check_console_route_guard.py` 把 `actuatorPaths.health() + "/**"` 里的 `"/**"` 当完整路径、导致那条
  `permitAll` 匹配一切的问题（改为纯字面量才算路径，动态参数单独计数，路由守卫补剥注释）。
  新增 `ActuatorPathsTest` 五例与 `ActuatorBasePathIntegrationTest` 五例，`SpaFallbackResourceResolverTest`
  增一例旧前缀必须 404。
- M150 开放 API 路径清单单一来源（ADR 0198）：一条开放 API 路径要在四处清单里生效——
  `ApiKeyFilter` 决定要不要验 API Key、`RateLimitFilter` 决定要不要按 IP 限流、
  `MerchantRateLimitFilter` 决定要不要计入商户配额、`ConsoleSecurityConfig` 决定要不要放行 CSRF，
  四处此前各自列一遍字面量（7 / 7 / **6** / 8）。`/api/plans`（ADR 0043）抄全了三处、**商户配额那处
  漏了**：商户密钥打 `/api/plans**` 完全不受配额约束，同一请求打到 `/api/subscriptions` 立刻 429。
  新增 `ApiPaths`（`PROTECTED` 7 / `MERCHANT_ALLOWED` 5 ⊂ `PROTECTED` / `PUBLIC` 1，`matches` 按
  路径段匹配）作为唯一来源，四个消费者全部改派生：CSRF 放行走 `csrfFreePaths()`、
  `permitAll` 的匿名可达清单走 `publicPaths()`、`/actuator` 留作 `ConsoleSecurityConfig` 独有的例外。
  新增第 41 个校验脚本 `check_api_prefix_lists.py` 六段（单一来源、集合关系、端点覆盖、死前缀、
  公开端点必须走到验签、自证计数）。`MerchantRateLimitIntegrationTest` 增两例把静态判定变成运行时
  事实：商户密钥连打 `/api/plans?limit=1` 四次第 4 次必须 429（改前是 200），同一密钥打
  `/api/reconciliation/batches` 仍是 403。八段反向验证全红。
- M149 开放 API 商户范围统一经 ApiMerchantScope（ADR 0197）：租户防线只藏在
  `ApiMerchantScope.of(merchantKey, merchantId)` 三行里，但 `ApiKeyFilter` 对**平台全局密钥也会写入
  默认商户**，只有商户密钥才额外写 `MERCHANT_KEY_ATTRIBUTE`。控制器里于是有两种看起来一样的写法，
  语义差一整档：走 `of(...)` 时平台密钥是 `null`（不限）、商户密钥是本商户；直接传 `merchantId` 时
  平台密钥被钉在默认商户上。实测 `/api/payments` 的建单、查询、退款、关单四个端点全用第二种写法，
  而 `queryPayment` 的语义是「跨商户按不存在处理」——**平台密钥查别家商户的支付单拿到 404**，退款与
  关单同样 404：超级密钥做不到的事商户密钥反而做得到，且 404 看着就是「这单不存在」，没有异常与日志。
  新增第 40 个校验脚本 `check_api_merchant_scope.py` 六段（前缀诚实、范围覆盖、禁止裸用 `merchantId`、
  `of(` 实参口径、白名单诚实、自证计数含 `of` 定义唯一）；三处控制器改走同一口径——支付四端点改
  `ApiMerchantScope.of`（平台密钥不再被限，商户密钥行为不变），订阅建单与建套餐改同一写法（行为
  不变），`#createFromPlan` 的归属与范围收敛成一个 `scope` 变量；`ApiMerchantScope.of` 在商户密钥
  却没有商户标识时抛 `IllegalStateException`，宁可 500 也不静默放开成全平台。新增
  `ApiMerchantScopeIntegrationTest` 三例（平台密钥跨商户查/退/关、商户密钥 404、建单归属）与
  `ApiMerchantScopeTest` 三例；八段反向验证全红，把 `PaymentController#get` 改回裸用后同一条集成测试
  立刻 200 → 404
- M148 控制台读接口必须真的按租户切片（ADR 0196）：控制台的两条防线各管一件事——
  `ConsoleSecurityConfig` 的 matcher 决定「谁能进路径」，方法体里的 `ConsoleSupport.tenantScope(user)`
  决定「进来的人看到哪些商户的数据」——组合起来才正确，但此前**没有任何东西检查这个组合**：ADR 0158
  守前端菜单/路由与后端角色三方一致、ADR 0190 守契约的 `security` 声明，都只问角色，不问切片。三个
  拆法都能在构建全绿的情况下发生：新增 GET 忘切片（`OpenApiContractTest` 只比路径与方法，控制台集成
  测试大多用管理员账号，而管理员 `tenantScope` 返回 null、切片与否结果一样，商户登进控制台就看到全平台）、
  把按商户切的 GET 挪进管理员门禁（商户 403，方法体里的切片变成永远 `null` 的死代码）、matcher 路径拼错
  （端点静默落到 `/api/console/**` 的 `authenticated()`）。实测现状 57 个控制台 GET：`authenticated()`
  44 个（切片 43、`/auth/me` 白名单）、管理员档 12 个、`permitAll` 1 个（`/auth/csrf`），把 `tenantScope`
  当切片用的管理员端点 0 个——正确性完全靠人记着。守卫一建就抓出两处真缺口，都是跨商户运营视图把门禁
  写在方法体里、配置里没有对应 matcher：`GET /api/console/settlements/monthly/statements/coverage`
  （ADR 0103 决策 2 的「哪家还没出」视图）被错列在 `HttpMethod.POST` 那组管理员 matcher 里、GET 从未
  命中，`GET /api/console/settlements/monthly/statements/drift-scan`（ADR 0107 的整月漂移体检）压根没有
  matcher 且 javadoc 明写「安全配置不加新规则，由这里按 403 拒绝」。本次把两条并进一条
  `HttpMethod.GET` 管理员 matcher（方法体判断保留作纵深防御，`driftScan` 的 javadoc 同步改写）；
  新增第 39 个校验脚本 `check_console_tenant_scope.py` 六段（GET 必须有切片或显式管理员门禁、把
  `tenantScope` 当切片用的 GET 不得被管理员门禁覆盖、每条 matcher 必须命中控制器映射、白名单写理由且
  必须命中、切片结果必须被消费、自证计数 GET ≥ 50 / `authenticated()` ≥ 40 / 管理员 ≥ 8 / matcher
  命中 ≥ 20），并把 `tenantScope` 的「切片」与「反向门禁」（`if (tenantScope(user) != null) throw`）
  两种用法分开判，否则纵深防御会被自己误报；新增 `ConsoleTenantScopeIntegrationTest` 四例（商户列表
  只剩本商户、传别家 `?merchantId=` 不能放宽、coverage / drift-scan / `GET /api/console/merchants`
  对商户 403 对管理员 200、管理员看到两个商户并可按 `merchantId` 收窄）。七段反向验证全红；另做一层
  运行时反证：把 `listSubscriptions` 的切片去掉后脚本仍绿（`tenantScope` 五个字还在），集成测试两例红。

- M147 控制台每个写入口都必须留痕（ADR 0195）：47 个控制台写映射里有 4 个方法体一条审计都不写——
  `POST /api/console/merchants`（`createMerchant`）、`POST /api/console/users`（`createUser`，带密码）、
  `POST /api/console/auth/login`、`POST /api/console/auth/logout`。既有守卫只守「已登记的动作用得对不对」，
  **从不问「这个写入口登记了没有」**：建商户意味此后一切流水挂在该 id 名下、建用户意味多一个人能登进
  控制台，两条都没有痕迹；成功登录也是零记录（登录失败限流只统计失败、审计落库失败告警只盯失败写入），
  账号被借用时没有任何线索，也分不清会话自然过期与主动登出。审计页筛「新建商户」只有空结果，看的人
  会得出「这段时间没人建过」。本次新增 `MERCHANT_CREATE` / `CONSOLE_USER_CREATE` / `CONSOLE_LOGIN` /
  `CONSOLE_LOGOUT` 四个动作（共 46 个）并在四个方法里补 `auditRecorder.record(...)`；登出必须在
  `SecurityContextHolder.clearContext()` 之前取 `Authentication`，未登录的登出是幂等 no-op、不写一条
  没有 actor 的审计；建用户的 detail 只写用户名与角色，**明文密码绝不进审计**；登录来源只取
  `getRemoteAddr()`，不解析 `X-Forwarded-For`（无可信代理时可被伪造）。前端 `AuditLogView.vue` 的
  `ACTION_OPTIONS` 与契约三处 enum（`AuditLogRow.action`、审计查询参数、`ReconTicketTimelineEntry.action`）
  同步到 46 值。新增第 38 个校验脚本 `check_console_write_audit.py` 六段（覆盖、动作必须是枚举、
  一个方法只记一条、豁免表必须写理由且命中、自证计数、引用动作必须已声明）与
  `ConsoleWriteAuditIntegrationTest` 五例（建商户、建用户 detail 不含明文密码、登录、主动登出、
  无会话登出被拒且不留空 actor 审计）；`AuditActionTest` 的动作总数断言由 42 改 46，并新增一例
  断言这四个动作都在枚举里。

- M146 CI 必须真的把构建产物起起来跑一遍（ADR 0194）：`docker` job 构建出 `yichen-pay:ci` 并用 Trivy
  扫过，但**从未 `docker run` 它**；`scripts/e2e.sh` 的 30 项断言只在开发者机器上跑过
  （`check_e2e_endpoints.py` 保证的是「脚本里的 URL 都在契约里」，不是「服务能起来」）。于是 Flyway
  在空库跑不通、`/actuator/health` 被改名、非 root uid 对 jar 没权限、ENTRYPOINT 丢掉 `exec`、
  `/api/dev` 因开关默认关闭而不注册，每一条都能让「构建绿 + 漏洞扫描绿」成立。本次新增
  `scripts/smoke.sh`：起 PostgreSQL（与 compose 同一个 pinned digest）+ 应用容器，等
  `/actuator/health` 返回 `UP`（`HEALTH_TIMEOUT` 默认 120 秒，容器提前退出立即失败），再以
  `BASE_URL` 指向该端口跑 `scripts/e2e.sh` 并把退出码原样透传，失败先 dump app 容器最后 200 行日志；
  容器/网络固定 `yichen-pay-smoke-{db,app,net}` 且带 `io.yichen.project=yichen-pay` 标签，清理只按
  精确名（不做全机级过滤）。`ci.yml` 的 `docker` job 在「汇总漏洞并阻断发布」之后新增「启动镜像并跑
  端到端冒烟」；新增第 37 个校验脚本 `check_smoke_wiring.py` 六段守住这条链（位置与顺序、真调 e2e
  且传 `BASE_URL`、不吞退出码、不许 `continue-on-error`、清理不许全机级过滤、变量后跟中文必须
  `${VAR}`）；`docs/operations.md` 新增「镜像冒烟」一节。

### 修复

- M145 「商户不存在」只有一个出口，且是 404（ADR 0193）：同一个条件在 9 个按商户写的控制台
  入口上给出三种结果——`POST /api/console/users` 与 `POST /api/console/merchants/{merchantId}/api-keys`
  抛 `IllegalArgumentException`（400）、Webhook 与结算/月度出单抛 `NoSuchElementException`（404）、
  `POST /api/console/plans` 一处不判（`plan.merchant_id` 外键违约 → 500 + `/error`）。判定本身还被
  手抄了五种形态（两份私有 `requireMerchant`、五处内联 `merchantExists`、两处「`UPDATE` 影响 0 行」），
  且只有批量出单对 `merchantIds` 做 `trim()`，其余入口不 trim。本次新增
  `ConsoleSupport.requireMerchant` 作为唯一入口：`null`/空白/查不到统一 `NoSuchElementException`
  （→ 404 + `{"message":"商户不存在: MRC-xxx"}`），**返回 `trim()` 归一化后的 id 且调用方必须使用
  返回值**；9 个写入口第一段调用它，两个私有 helper 删除，`createApiKey` / `createUser` 由 400 改判
  404，`updateMerchantStatus` / `updateMerchantQuota` 的「影响 0 行」降级为 `IllegalStateException`；
  契约补 3 处 404（`consoleCreateUser`、`consoleCreateMerchantApiKey`、`consoleCreatePlan`）；
  `docs/api.md` 写明该 404 语义与商户号归一化。新增第 36 个校验脚本
  `check_console_merchant_guard.py`（单点实现、结构覆盖、反向不漏、出口形态、契约 404、自证计数）
  与 `ConsoleMerchantGuardIntegrationTest` 六例。

- M144 请求体文本的列宽上限必须显式拒绝（ADR 0192）：契约 79 个请求体文本属性里只有 5 个
  声明了 `maxLength`，各聚合的 `requireText` 只判「非空」，长度上限的唯一执行者是建表
  `VARCHAR(n)`；而 `ApiExceptionHandler` 里没有 `DataIntegrityViolationException` 处理器，于是
  65 字商户订单号、65 字订阅客户号、256 字支付方式 token、129 字幂等键全部在 `INSERT` 那一刻被
  PostgreSQL 拒绝，冒到 `/error` 变成 500——调用方看到「服务端故障」，真实原因是「多了一个字符」，
  重试永远不会成功。同轮挖出两处相邻缺口：`recon_diff_ticket.remark` 控制台批量入口校验 200 字、
  开放 API 的 `POST /api/reconciliation/tickets/{ticketId}/resolve` 一个字都不判（513 字直接撞
  `VARCHAR(512)`）；`price-migrations.limit` 的 `clamp` 把 0 当默认值、把 5000 截成 1000 返回 200，
  与契约 `minimum: 1, maximum: 1000` 矛盾。本次新增 `app.support.ColumnWidths`（`表名.列名` 为键，
  唯一入口 `requireWithin` 只判上限、`null` 放行，超宽 400 且消息带列名与实收长度），接入支付创建、
  退款、订阅创建、套餐创建、支付方式绑定、控制台商户/密钥/用户、Webhook 配置、流水导入八个入口；
  工单说明上限收敛为 `ReconciliationService.REMARK_MAX_LENGTH` 一处、两个入口共用；契约 26 个
  请求体属性补 `maxLength`（默认等于列宽）并在 `docs/api.md` 写明 400 的列宽文案；新增第 35 个
  校验脚本 `check_body_lengths.py`（DDL↔登记表、契约↔登记表、登记表↔运行时宽度与调用点、反向
  未登记、请求体区间不许钳制、自证计数）与 `ColumnWidthsTest` / `RequestBodyLengthIntegrationTest`
  共十例。

- M143 错误响应的 `message` 必须由所有出口真实返回，429 / 413 必须显式声明（ADR 0191）：
  契约 `ErrorResponse` 把 `message` 列为必填（366 个错误响应条目里 356 个引用它），运行时却有
  两类出口不给——29 处 `new ResponseStatusException(...)` 与 Spring 兜底（未映射 404、方法不支持
  405、CSRF 403、未捕获 500）都落到 `/error`，body 是 `{timestamp,status,error,path}`，前端
  `errorMessage()` 读 `data.message` 读不到就退化成 axios 的英文串。同时限流返回的 429、
  请求体上限返回的 413 在契约里一条都没声明，`Retry-After` 也只存在于代码里。本次新增
  `@ExceptionHandler(ResponseStatusException.class)` 与
  `ApiErrorAttributes extends DefaultErrorAttributes`（Spring Boot 4 的包是
  `org.springframework.boot.webmvc.error`），契约补 `RateLimited` / `PayloadTooLarge` 两个复用响应
  并给 31 个开放 API 操作补 429、11 个带 body 的补 413、14 处无 body 形状的错误响应补
  `ErrorResponse`；新增第 34 个校验脚本 `check_error_responses.py` 与
  `ErrorResponseShapeIntegrationTest` 四例
- M142 契约的鉴权声明必须逐操作显式（ADR 0190）：
  `docs/openapi.yaml` 第 19 行有一条全局 `security: [{ApiKeyAuth: []}]`，136 个操作里 21 个显式
  `ApiKeyAuth`、102 个显式 `ConsoleSession`、3 个显式 `security: []`（`/api/notifications/{provider}`、
  `login`、`csrf`），剩下 10 个（支付 4、对账 5、调试 1）省略 `security` 键、靠继承全局工作——
  现状是对的，但正确性挂在一行全局声明上且无人检查。`security: []`（显式公开）与「不写」（继承全局）
  只差几个字符而语义相反；删掉全局那四行，10 个端点当场从「需要 key」变「无需鉴权」，而
  `OpenApiContractTest` 只校验路径与方法、`mkdocs --strict` 只查链接，全部绿——文档说公开、
  运行时 401；反过来把 `PROTECTED_PREFIXES` 的 `/api/plans` 写成 `/api/plan`，21 个操作运行时裸奔、
  契约照旧说「要 key」。新增第 33 个校验脚本 `check_contract_security.py`（六段判定 + 自证计数），
  要求每个操作显式声明、公开集精确等于后端放行集、每个保护前缀都被契约操作命中；同轮给 10 处补
  `security: - ApiKeyAuth: []`（136/136 全部显式）。新增 `ContractSecurityIntegrationTest`
  把清单与真实请求对上（31 个受保护操作不带凭据必须被 `ApiKeyFilter` 拦下、1 个公开操作不得被拦）。
- M141 查询参数的契约区间必须显式拒绝（ADR 0189）：
  契约里带 `minimum` / `maximum` 的 query 参数实测 41 个条目（70 行约束），后端此前分成四种处理、
  没有一种是显式拒绝：`ConsoleSupport.pageSize` 用 `Math.min(Math.max(size, 1), 100)` 静默钳制，
  账本三处 `limit` 同样钳制，结算月报的 `clamp` 对负数回落默认值，`manual-reviews` 自写一份上限
  200 而非 100 的钳制，其余 12 处直接透传。后果是 `?size=500` 返回 200 + 100 条且 `size` 字段也报
  100、`limit=-5` 拿到一份看起来正常的 200 条报表，调用方无从察觉少了数据。
  新增 public 的 `app.support.QueryRanges.requireRange`（控制台与开放 API 共用，越界抛
  `IllegalArgumentException` 由 `ApiExceptionHandler.badRequest` 映射成 400 且错误体带 `message`——
  第一版用 `ResponseStatusException` 落到 `/error` 只回一句 `Bad Request`，400 成立却说不清哪个
  参数越界）；`page` / `pageSize` 与 17 处 `limit`
  全部换成显式拒绝；开放 API 五处只有上界的 `limit` 补 `minimum: 1`；`manual-reviews` 的 `size`
  补上结构化区间。新增第 32 个校验脚本 `check_query_ranges.py`：契约侧展开 `$ref` 取带区间的 query
  参数，后端侧认两种 `@GetMapping` 写法、括号配平截方法体、取 `int` 型 `@RequestParam`，判
  「有 `requireRange` 且实参与契约字面相等」为绿、「被 `Math.min/max` 包住」为红「静默钳制」、
  「都没有」为红「未做边界校验」，两侧自证计数各 ≥ 8。
  `ConsolePlanIntegrationTest` 两处 `?size=200` 收敛到 `100`；新增 `ConsoleQueryRangeIntegrationTest` 七例。
- M140 分页容器的元素类型三方一致（ADR 0188）：
  ADR 0186 把 `PageResult<T>` 与 12 个 `XxxPage` 配了对，比的是容器字段（`items/total/page/size`），
  从没问过容器里装的是什么。装的东西是两处手抄——契约 `PaymentPage.items.items.$ref` 与前端
  `http.get<PageResult<ConsolePayment>>`，中间没有守卫。契约改元素而前端不改不红
  （`OpenApiContractTest` 不校验语义、前端单测 mock 掉 `http`，线上列表每行字段全 `undefined`）；
  前端省略 `http.get` 泛型也不红（axios 返回 `any`，`PageResult` 蒸发、`items` 变 `any[]`）。
  新增第 31 个校验脚本 `check_page_items_contract.py`：串起「契约 Page 元素 → 契约 `GET` 200 的
  Page → 前端 `PageResult<X>` → 路径命中端点」四段并要求两端元素配对，4 组不同名走显式别名表，
  返回 `Promise<PageResult<X>>` 的函数必须写成 `http.get<PageResult<X>>`，Page 块内 `$ref` 恰好一处
  且指向真实存在的 schema，两侧自证计数不少于 12。
- M139 契约属性两种写法与解析器自证不漏（ADR 0187）：
  枚举溯源守卫（ADR 0168）按缩进切属性，只认 block 写法，写成等价的 flow mapping
  （`periodUnit: {type: string, enum: [DAY, MONTH]}`）就完全不认识——4 处 `periodUnit`
  既不要求 `x-enum-source` 也不比对取值域；更糟的是 flow 行不更新当前属性，`enum` 值被并进
  上一个 block 属性（真实契约里 `InvoiceDetail.kind` 因此被 `status` 的四个值污染，
  `REASONS` 里那条理由正是照着假值域写的）。解析器改为「名字 + 冒号」切边界、按冒号后内容
  判 block / flow 形态，并新增自证不漏计数（辖区内 `enum:` 行数必须全部归属到属性）；
  4 处 `periodUnit` 保留 flow 写法并补 `x-enum-source: enum:PeriodUnit`；
  `InvoiceDetail.kind` 改 `enum:InvoiceKind`、删 `REASONS` 假理由、`MIN_CONTRACT` 3 → 2；
  `MIN_FIELDS` 30 → 47。
- M138 未配对结构的显式裁决：一对多别名与豁免清单（ADR 0186）：
  同名守卫只比 80 个同名结构，其余 91 个 schema 与 42 个 interface 一直无人区；解析器
  `spec_schemas()` 还按「全文件 4 空格缩进」误把 `paths` 的 get/post/put/delete 与
  `components.securitySchemes`/`parameters`/`responses` 的定义算成 schema（172 虚高 15）。
  解析器改为只认 `components.schemas`（172 → 157）；`ALIASES` 支持一对多（`PageResult` ↔
  12 个 `XxxPage`）；新增 `UNPAIRED_SCHEMAS` / `UNPAIRED_TS` 双向豁免表，未配对集合必须恰好
  等于豁免键集合（少登记即红、僵尸豁免也红）。铺开后别名 1 → 28 组 / 39 对、豁免 38 + 15、
  比对字段 550 + 550 → 833 + 833，并修掉契约两处真缺口：`InvoiceDetailView` 补 `kind`
  （后端 `Objects.requireNonNull` 永远非空，前端也非可选，补进 required）、
  `SubscriptionDetailView` 补账期快照与待生效变更六个字段（`periodUnit` / `periodLength` /
  `periodAnchorDay` / `pendingPlanCode` / `pendingAmountMinor` / `pendingEffectiveAt`，
  都不入 required）。

- M137 退款形状三方一致：显式别名配对与后端视图登记表（ADR 0185）：
  契约 `Refund`、后端 `ConsoleViews.RefundRow`、前端 `types.ts` 的 `ConsoleRefund` 是同一份退款的
  三处手抄，而 ADR 0151 的类型守卫只比同名结构，`ConsoleRefund` 与 `Refund` 名字不同，从 M103 起
  没有任何脚本比对过一次；后端 record 侧更是从来没人守。新增显式别名机制
  `check_console_types_contract.py` 的 `ALIASES = {"ConsoleRefund": "Refund"}`（含四条反证：目标 schema
  存在、两侧名字不同、TS interface 存在、不与同名配对撞车），新增第 30 个脚本
  `scripts/check_console_view_shapes.py` 守后端视图 record ↔ 契约 schema（`VIEW_FOR_SCHEMA` 登记
  `RefundRow → Refund`，字段名双向、标量类型映射、基本类型字段必须在 required 里、两侧必须真实抽到），
  并把 CI console job 挂上该脚本。六段反向验证全红。

- M136 SDK 数据模型与契约 schema 必须双向一致（ADR 0184）：
  SDK 的四个 record 与契约 `components.schemas` 是两处独立手抄，而 SDK 关掉了
  `FAIL_ON_UNKNOWN_PROPERTIES`，字段改名后基本类型静默变 0。新增 `scripts/check_sdk_models.py`
  （第 29 个脚本）：字段名双向、基本类型字段必须在契约 `required` 里、类型映射逐字段成立、
  两侧都必须真实抽到，登记表与 `model/` 目录双向齐平。同一期修正三处契约缺陷：新建
  `OpenPaymentDetail`（10 字段，与实现和 SDK 一致）给三个返回开放支付单详情的端点、
  删除多承诺 `manualReview` 的 `ConsolePaymentDetail`、控制台详情改引用 `PaymentDetail`
  （12 字段）——前端 `PaymentDetail` interface 的对齐从同名巧合变成真配对。
- M135 SDK 与后端之间的协议常量必须两侧一致（ADR 0183）：
  `yichen-pay-sdk` 把与服务端的协议手抄了一遍——三个端点、API Key 头名、Webhook 签名前缀、HMAC 算法。
  两侧都是字符串字面量、无一处比对，而 SDK 的 11 个测试用本地 `HttpServer` 桩、桩对任意路径与头名都返回 200，
  漂移在 SDK 侧完全不可见：端点漂移是接入方全部 404、头名漂移是全部 401、签名前缀或算法漂移是验签全部失败
  而通常只记一条日志。新增 `scripts/check_sdk_protocol.py`（第 28 个脚本）：SDK 端点命中契约、
  三组字面量对逐组相等、每一对的两侧都必须真实抽到，并要求 execute 数不低于 3、端点集合不低于 3。
- M134 e2e 脚本调用的端点必须命中契约（ADR 0182）：
  `scripts/e2e.sh` 是发布前唯一的端到端验收，19 处 `request` 调用的路径是手抄契约的字面量。
  前端（ADR 0142 / 0147）与文档（ADR 0181）都有守卫，shell 两头不覆盖：方法写错是 405、路径少一段是
  404、query 键改名是 Spring 静默回落默认值，`bash -n` 全通过，跑起来只看到「期望 200，实际 404」。
  新增 `scripts/check_e2e_endpoints.py`（第 27 个脚本）：端点命中契约、query 键是参数子集、
  运行面端点白名单必须真被调用、不许绕过 `request()` 直接 curl，并要求 `request()` 定义存在、
  调用数与端点数不低于 15 / 8。
- M133 docs/api.md 的端点表格必须与契约双向一致（ADR 0181）：
  `docs/api.md` 是文档站的 API 参考，正文写着「契约以 `openapi.yaml` 为唯一事实来源」，但它本身是
  手抄的 Markdown 表格。`mkdocs build --strict` 只查链接与导航、`OpenApiContractTest` 反射控制器不比文档、
  `check_console_api_paths` 比的是前端代码，于是四种漂移都静默：路径写错一个字母（读者 404）、
  契约新增开放 API 而文档没补、文档多写一个契约没有的 query 键（Spring 静默丢弃并回落默认值）、
  契约按业务对象改名路径变量而文档停在旧名。新增 `scripts/check_api_doc_contract.py`（第 26 个脚本）：
  R1 文档「方法 + 归一化路径」命中契约、R2 契约里非 `/api/console/` 的操作必须全部在文档、
  R3 文档 query 键必须是契约参数的子集、R4 归一化命中后再比路径变量名序列；另加格式守卫与三条下限。
  R1 刻意用归一化路径——精确匹配会让 R4 永远不触发，成为永真判定。CI 挂在 docs job 的
  `pip install` 之后（脚本 `import yaml`，docs job 的 setup-python 3.12 解释器不自带 PyYAML）。
- M132 CHECK_COLUMNS 必须与迁移双向对齐，解析器不得依赖词表（ADR 0180）：
  `CHECK_COLUMNS` 是 10 个列名的手写集合，同时又是解析器的输入——两处
  `if col not in CHECK_COLUMNS: continue` 过滤掉词表外的列，`COLUMN_DEF` 又从词表派生的
  `COLUMN_ALT` 拼出，于是漏收一列会让这一列在 `live` 与 `has_column` 里同时消失，
  R1 / R1b 一起看不见。漏收已登记列会被 R6 与状态域守卫间接抓住，但**新增一列带 CHECK、
  只加迁移不加词表**时脚本原地 `[OK]`（临时迁移实测）。改为解析器返回全部带 CHECK 的列、
  词表只做关注范围，并新增 R8 双向对账与 `MIN_CHECK_COLUMN_NAMES=8`。
- M131 列守卫的枚举名必须能对上状态域，对不上的要显式豁免（ADR 0179）：
  ADR 0178 守的是「域声明的列必须被列守卫看见」，反方向的「列引用的枚举是不是某个域」仍是空白。
  `check_column_domains.ENUM_BY_COLUMN` 的 19 条映射按枚举类名写，
  `check_status_labels.DOMAINS` 的 12 个 enum 域按短名写，两份登记各自完整却无一处比对。
  实测 15 个被引用的枚举里 6 个在域表找不到同名域：`ReconTicketStatus`↔`TicketStatus`、
  `ReconciliationDiffType`↔`DiffType` 是同一份 `.java` 的两个名字，两边取值恰好相等所以谁都不报，
  一旦只改一侧的 `source` 或枚举名，域与列的取值就各自漂移；`Direction`、`ItemKind`、`Kind`、
  `PeriodUnit` 则根本没有域，`journal_line.direction` 虽被 CHECK 与后端枚举双重上锁，
  前端标签与契约溯源都不覆盖它。
- M130 白名单必须给出取值域来源、域绑定的列必须被列守卫看见（ADR 0178）：
  `check_column_domains` 的 `NO_ENUM` / `NO_CHECK` 两本白名单准入条件只是「(表, 列) 在迁移里
  存在」，值是一句话——「有 CHECK 没枚举」与「有枚举没 CHECK」靠人话通过。更严重的是它与状态域
  两张皮：M129 那 6 个读建表 CHECK 的域读的正是列守卫守的列，两边集合必然相等却无一处比对，
  域的 `check:` 写错列名会读到另一列 CHECK 照样通过；域还能声明列守卫根本不认识的列
  （`OutboxAggregateType` 绑 `outbox_event.aggregate_type`，该列不在 `CHECK_COLUMNS` 也不在
  `ENUM_BY_COLUMN`），而 `has_column` 只收关注列会先报「迁移里找不到这一列」的假错、把真错盖住。
  决策：白名单值必须是 `domain:<域名>`（域存在、绑定同一列、有 CHECK 时集合相等）或
  `free:<理由>`（并反查该列确实没有域绑定）；域绑定的列必须真实存在且必须出现在列守卫的某本
  登记里；新增全列解析 `all_columns()` 把「列不存在」与「列没人认」分开报。`NO_ENUM` 10 条里
  6 条改 domain、4 条保留 free，`NO_CHECK` 新增 1 条 domain，合计 7 处指向域（`MIN_DOMAIN_BOUND=7`）。
  七段反向验证全红且各自独立。踩到的坑：沙箱 `sys.pycache_prefix` 让「改坏→恢复」在同一秒内被
  判为同一版本、继续用旧 pyc，表现为「恢复后仍报错」。
- M129 契约枚举溯源到状态域、白名单不得是伪装的自定义（ADR 0177）：`x-enum-source: contract`
  的含义是「这里没人守，只靠一句人话说明」，而脚本只做「`REASONS` 有条目就不报」的单向检查。
  M128 落地后 12 条白名单里 10 条并非「后端没有单一来源」，而是来源存在却没接上：账龄四档对应
  `AgingBucket` 域、角色对应 `app_user.role` 建表 CHECK、三处结案对象对应 `manual_review.target_type`、
  三处结案结论对应 `manual_review.conclusion`、聚合类型对应 outbox 聚合取值。域与契约各自漂移时
  （CHECK 新增一个结论值、前端角色表加第三种角色），契约 / 前端标签 / 后端 CHECK 三处再无任何
  脚本比对，构建全绿而使用方把新值当未知值。决策：新增第五种溯源 `domain:Name`，按名取状态域、
  要求集合相等并分方向报错，新增 `MIN_DOMAIN_SOURCED=8`；新增 R5——标 `contract` 而取值恰好等于
  某个状态域即报错并给出应写的 `domain:Xxx`，白名单 12 → 3 条、`MIN_CONTRACT` 4 → 3；聚合类型与
  结案对象取值都是 `{PAYMENT,REFUND}` 但语义不同，不给 R5 开例外清单而是新建 `OutboxAggregateType`
  显式域（域按名引用、同值不冲突）；连带补 `UserRole`、`ManualReviewTargetType` 两个缺失的域，
  加 `UserRole` 后立刻报出 `UserListView.vue` 的角色三元只有两个分支（后端加角色会一律显示成
  「商户用户」），提成 `ROLE_LABELS` / `ROLE_CLASSES` 标签表。域数 20 → 23（12 枚举 / 6 check /
  5 explicit），契约 10 处 `contract` → `domain:`，六段反向验证全红且恢复后回绿。
- M128 字面量状态域的取值必须显式声明、扫描降级为存在性反证（ADR 0176）：`check_status_labels`
  里有 7 个域标着 `rule: "literals"`，把源文件（或整个目录）里所有大写蛇形串扫出来当域。域因此随
  文件里任何无关内容漂移，而前端标签覆盖、契约枚举溯源、前端字面量联合三条守卫都拿漂移过的集合
  当权威。四个缺口：`ReconBatchStatus` 扫出 `{COMPLETED,SUCCEEDED}` 而建表 CHECK 是
  `{COMPLETED,FAILED}`（缺 `FAILED`、多出支付回调的 `SUCCEEDED`）；`ReconStatementStatus` 的
  来源是整个 `app/reconciliation` 目录，而 `recon_statement` 表不存在，域是凭空的；
  `MonthStatementStatus` 把漂移结论、出单覆盖、重跑结果三种语义混成 11 元域；`AgingBucket` 扫含
  全部控制台 SQL 的大文件，十元域里混进 `JOIN`/`DEBIT`/`CREDIT`/`PAYMENT`/`REFUND`/`SETTLEMENT`。
  另发现 `check_contract_enums` 自己维护了第二份域加载器（按 `rule == "enum"` 分流、其余扫字面量），
  以及前端的批量出单四标签对应的后端取值域从来没有名字。决策：域规则收敛成 `enum` / `check`
  （读建表 CHECK，单一来源在迁移）/ `explicit`（显式清单 + 理由），`literals` 废除；`source` 降级为
  存在性反证（域里的值必须真被用过，源码多出的词不进域）；CHECK 里的预留值登记成 `reserved` 并双向
  校验（必须在域里、且必须真的没被写入，一旦写入即失效）；`check_contract_enums` 改为直接复用
  `load_domains()`，判定范围从 required 扩到全部域。域数 19 → 20（12 枚举 / 4 check / 4 explicit），
  契约侧识别 56 → 69 处状态枚举、豁免 4 → 6 条。六段反向验证全红且各自独立。
- M127 枚举列的值域从 `status` 扩到全部带 CHECK 的列（ADR 0175）：ADR 0174 的守卫只认一个列名，
  而迁移里以 `CHECK (col IN (...))` 上锁的列有 10 个。三列有枚举语义却一条 CHECK 都没有：
  `channel_statement.kind`（写进第三个值会让 `(provider, kind, biz_no)` 唯一键多出一条永远匹配
  不上的流水、对账变 `CHANNEL_ONLY`）、`recon_diff_ticket.diff_type`（建工单时抄写，抄错一个字母
  工单照建但差异面板查不到）、`settlement_month_statement_item.batch_status`（月报与批次台账数字
  不合而两侧都「钱没错」）。新增 `V39__add_enum_column_checks.sql` 补三条 CHECK（月报行取
  SETTLED/REVERSED 的运行时子集，不用 NOT VALID）；`check_status_literals.py` 删除、新增
  `check_column_domains.py`：域键从「表」改成 (表, 列)（`direction` 与 `target_type` 都是同名
  不同域，按列名挂必然错配）、R1 定义侧支持 CREATE 内联 / ALTER ADD / 可空列 / DROP 按约束名反查、
  R1b 缺约束侧（有枚举列却没 CHECK 必须进白名单，正是它报出上述三列）、R2 引用侧覆盖 178 处字面量、
  CTE 名与派生表别名与聚合投影伪列必须逐条登记。六段反向验证全红（ADR 0175）
- M126 状态列的值域以建表 CHECK 为单一来源（ADR 0174）：状态取值有三份口径——建表
  `CHECK (status IN (...))`、后端状态枚举、SQL 字面量（100 处、22 个取值），而只有枚举被守过。
  `payment_order` / `refund_order` 是 V1 元老表，状态列一直没有 CHECK（同期及之后的 11 张表全都有），
  最贵的两张反而能写入任意字符串：写进 `'SUCCESS'` 后 `valueOf` 抛 500，或按 `= 'SUCCEEDED'`
  过滤的面板查不到它、单据静默从视图里消失；枚举改名时 SQL 字面量不为所动，运行时恒 0 或恒空。
  新增 `V38__add_payment_refund_status_check.sql` 给两张表补 `ck_payment_status` /
  `ck_refund_status`（刻意不用 NOT VALID，历史脏值应让迁移失败）；新增第 25 个校验脚本
  `check_status_literals.py`：R1 按版本顺序解析 CHECK 有效域并与后端枚举双向比对（无枚举的表进
  白名单逐条写理由），R2 校验主代码 100 处 status 字面量落在所属表域内（作用域优先取所在 Java
  字符串字面量，无别名的 60 处靠字面量内最近表解析）；接入 CI 的 docs job。
- M125 审计动作的引用侧纳入守卫（ADR 0173）：动作名除调用点外还有两处引用落点没有守卫。
  ① 契约里同一个枚举出现两次，`AuditLogRow.action` 是 42 值，而 `GET /api/console/audit-logs` 的
  `action` 查询参数停在 13 值——按契约校验的调用方永远筛不出另外 29 个动作，且返回 200 + 空列表；
  ② `ConsoleQueryRepository.countManualActions` 的三条统计 SQL 与 `V28` 迁移写死了动作名，
  枚举改名时编译与 CI 都不报错，运行时表现为运营总览人工介入「恒 0」。查询参数 enum 补齐 42 值并加
  `x-enum-source: enum:AuditAction`；三处 SQL 改参数绑定 `AuditAction.X.name()`；`check_audit_actions.py`
  新增 R9（查询参数枚举与溯源）与 R10（主代码禁止动作字面量、迁移字面量必须命中枚举）；
  `OpenApiContractTest` 增加一例在 test job 再守一遍。五段反向验证全红。
- M124 审计落库失败的可见化与列宽守卫（ADR 0172）：审计写入刻意 `catch (RuntimeException)` 只打一行
  ERROR，代价是审计丢失完全静默；而 `audit_log.target_type` 是 `VARCHAR(32)`，现有最长资源名
  `SETTLEMENT_MONTH_STATEMENT_BATCH` 正好 32 字符零余量，再长一格就被数据库拒绝并被 catch 吞掉。
  列宽改为只从 Flyway 建表语句解析，`check_audit_actions` 新增 R7（`AuditAction` 常量名 ≤ action 列宽、
  静态资源名 ≤ target_type 列宽、解析不出列宽即报错）与 R8（`ConsoleAuditRecorder` 列宽常量必须等于 SQL）；
  recorder 写前按列宽截断并累加 `yichen.audit.truncated{column}`（宁可留截断审计，也不让 DB 抛掉整条）；
  `catch` 分支增加 `yichen.audit.write_failed` 计数器，新增告警 `YichenAuditWriteFailures`
  （promtool 16 → 17 rules）与对应语义测试、运维文档指标字典与处置表；单测 13 例。
- M123 审计动作收敛成枚举、动作与资源的配对变成可校验事实（ADR 0171）：控制台 42 个审计动作原来是
  44 个调用点上的裸字符串，拼错编译通过、测试大概率通过，审计只多一条谁都不认识的动作；动作与
  `targetType` 的配对没有任何约束，而 `target_type` 是审计查询的主维度；契约两个 `action` 字段仍是
  `contract` 豁免。新增 `app.console.AuditAction`（42 常量、各带一行 javadoc），
  `ConsoleAuditRecorder` 加按枚举接收的重载（内部取 `name()`，旧字符串签名保留），44 个调用点全改传
  枚举；动作与资源**刻意不做一对一**（`MANUAL_REVIEW_MARK` 按单据类型分叉、`MANUAL_REVIEW_REVOKE`
  的资源运行期取自被撤销的记录），改成「除两条写明理由的白名单外不许跨资源」；
  `check_audit_actions` 新增 R5（枚举常量与调用点引用双向相等）与 R6（动作不跨 `targetType`），
  契约两处 `action` 改标 `x-enum-source: enum:AuditAction`、`REASONS` 删两条（21 → 19）；
  `AuditActionTest` 5 例 + `ConsoleAuditRecorderTest` 4 例。
- M122 差异工单状态建成枚举并纳入状态机文档（ADR 0170）：`OPEN` / `RESOLVED` 在后端是两个散落的
  字符串常量（`ReconciliationServiceImpl` 一份、`BacklogMetrics.TICKET_STATUSES` 手抄一份），契约里有
  enum、状态机文档里根本没有这一节。`OPEN → RESOLVED` 的单向约束只体现在两处 `if (RESOLVED.equals(…))`
  分支里，没有白名单承载，写一个「重开」路径不会有任何东西拦；监控口径另抄一份，新增状态时指标
  静默少一类。新增 `core.reconciliation.ReconTicketStatus`（`OPEN → RESOLVED`、`RESOLVED` 终态，
  带 `canTransitionTo` / `isTerminal`），服务删两个常量改枚举 `.name()`，`BacklogMetrics` 状态列表
  改成枚举派生；`docs/state-machine.md` 加「差异工单」一节，`check_state_machine_doc` 的 `SECTION_ENUM`
  加映射、`MIN_ENUMS` 6 → 7、`MIN_DOC_ROWS` 28 → 29；`check_status_labels` 的 `TicketStatus` 域从
  `BacklogMetrics` 字面量改到枚举（否则守卫自己报「解析不到任何取值」）。批次状态 `COMPLETED`
  只有一个取值，本期不建模。六段反向验证全红。
- M121 差异类型收敛成枚举、契约子集必须写明理由（ADR 0169）：ADR 0168 的 21 处 `contract` 里差异类型
  占 6 处，后端只有一个 `private static final String MATCHED`，其余四值散在 `ReconciliationServiceImpl`
  的字面量与 `ConsoleQueryRepository` 的 `i.diff_type = '…'` 过滤条件里。这个口径同时被对账页、
  差异工单与结算出账闸门使用，改错一个字符串全都不报错。新增 `core.reconciliation.ReconciliationDiffType`
  五值枚举，`diffType(...)` 返回枚举、三处构造点传 `.name()`；契约六处改标 `enum:ReconciliationDiffType`，
  四处真子集（工单两处、闸门、重跑前值）用 `x-enum-subset` 写明为什么某些值不会出现；
  `check_enum_sources.py` 加子集两段与 `MIN_SUBSET`、`REASONS` 删六条、`MIN_CONTRACT` 15 → 12；
  `check_status_labels.py` 的 `DiffType` 域从 `ReconciliationServiceImpl` 的字面量改到枚举——
  不改这一处，本期改动会让「前端标签键必须有后端出处」这条守卫自己失效。七段反向验证全红。
- M120 契约枚举必须溯源到取值域（ADR 0168）：ADR 0167 守住了「前端联合 ↔ 契约 enum」，ADR 0156
  守住了状态域，但契约 61 个带 `enum` 的字段里 38 个是非状态字段——ADR 0156 明确写着「交给别的检查」，
  而那个检查并不存在。后果：后端取值域与契约 `enum` 之间没有机器可读的绑定，后端加值、契约静默落后。
  首跑抓到 `LedgerIntegrityIssue` 七个常量（`DUPLICATE_ENTRY` 同一笔钱被独立记了两次，ADR 0130
  决策 5）而契约 `issue` / `issue` 停在六个值——前端联合与标签表都包含它，只有对外契约落后。同批补
  `ChargeRecoverResult.outcome` / `RefundReplayResult.outcome` 的 `enum`（描述早已点名
  `SettlementOutcome` / `RefundReplayOutcome`）与 `ReconTicketTimelineEntry.action` 的 42 值全集。
  新增 `scripts/check_enum_sources.py`：非状态 `enum` 字段必须写 `x-enum-source`，取
  `enum:类型名`（值集合等于后端 Java 枚举常量集合）、`sql:列名`（等于后端 SQL 字面量集合）、
  `contract`（进 `REASONS` 白名单逐条写理由与守卫，命不中报豁免失效），四个下限防空真。
- M119 前端字面量联合与契约字段 enum 双向一致（ADR 0167）：同一个取值域有四处声明（后端枚举、契约
  `enum`、前端字面量联合、前端标签表），前三处各有守卫，唯独字面量联合的**取值集合**没人比——
  ADR 0151 只比字段名。首跑抓到 `LedgerIntegrityFinding.orderType`：契约只声明
  `PAYMENT / REFUND / SETTLEMENT`，后端账本巡检 SQL 里还有 `MANUAL`（人工补账凭证）与 `REVERSAL`
  （无源红冲），前端写对了五个、契约漏两个。按契约写 `switch` 的外部调用方会把这两类当未知值，
  而它们正是「账对不上要人介入」的单据。新增 `scripts/check_ts_enum_contract.py` 四段：
  前端联合 → 契约必须有 enum、两侧取值集合相等（差异按方向说清后果）、前端写宽类型只计数不算错、
  四个下限防空真（ADR 0165）；契约三种 enum 写法（单行 / flow / 块状数组）都认，`null` 归可空性
  守卫不参与比较。契约补 `orderType` 的 `MANUAL` / `REVERSAL`。六段反向验证各自独立全红。
- M118 错误码表与后端异常映射双向一致（ADR 0166）：`docs/api.md` 的「错误码」表同时承诺「哪些码会出现」
  与「响应体长什么样」，两层都没人核对。首跑抓到三处真缺口：403 整行缺失（`ApiKeyFilter` 的「商户已停用，
  API Key 暂不可用」「该 API Key 无权访问此接口」与 `ConsoleSecurityConfig` 的「无权访问」）；409 的示例
  `{"message":"支付单已被并发修改"}` 在仓库里一处都不存在（真实是 `支付单并发冲突，请重试: PO-xxx`）；
  502 的示例 `{"message":"所有渠道下单失败: ..."}` 是内部异常文案，handler 刻意替换成固定的
  「支付渠道暂时不可用，请稍后重试」（脱敏取舍）。新增 `scripts/check_error_codes.py` 四段：文档码 → 后端出口、
  后端码 → 文档行、示例 message 必须按前缀命中「写死文案 + 原样回传的异常构造字符串（含 `super("…")`）」池、
  以及表行数 / 示例数 / 池大小下限（ADR 0165）。文档表由 7 行改 8 行、8 个示例改 14 个，409 的含义扩到七类
  真实来源，401/429/400 各补漏项，502 写明固定脱敏。六段反向验证各自独立全红。
- M117 校验脚本的空真：一侧扫到 0 条不得报 OK（ADR 0165）：前二十多期的每期验收都有一条反向验证，
  但那是**人肉**做的——它证明的是「这一期改坏的那一处会被抓到」，不证明「脚本在一条都解析不到时会
  不会红」。而每个校验脚本比的都是两个集合：「A 的每个元素都在 B 里」，**集合为空时永远成立**
  （vacuous truth）。解析器一旦退化（文件换了写法、挪了字段、多了一层嵌套），脚本不报错，而是报一个
  漂亮的 `[OK]`，构建全绿、文档站照发，守卫静默消失。本期先用统一变异（把脚本里所有 `re.compile`
  的 pattern 换成永不匹配的 `(?!x)x`，在 `scripts/` 下生成临时副本运行，退出码 0 即假守卫）体检 21 个
  脚本，再对变异导致语法错误的 7 个做单常量精细变异，确证 3 处退出码 0：`check_metric_names` 的引用侧
  （`alerts.yml` 17 处、面板 `expr` 9 处，0 处时输出「67 个注册指标：alerts.yml 的 0 个、面板的 0 个
  引用全部可溯源」——而这条守卫正是为「PromQL 对不存在的指标不报错、只返回空集」立的），
  `check_adr_index` 的交叉引用侧（`ADR NNNN` 与 `adr/NNNN` 两种写法共用一个 `refs` 累加器，**任一
  失配时另一侧仍在数**：1318 或 109 看着都像正常值，只有两个都失配才掉到 0，比「没下限」更隐蔽），
  `check_release_coordinates` 的仓库链接侧（同一段代码里，镜像坐标那侧有「一处真实坐标都没扫到」的
  检查，紧邻的仓库链接那侧没有——典型的写一半）。修法：引用侧补下限并**拆开计数**
  （`MIN_ALERT_REFS=12`/`MIN_DASHBOARD_REFS=5`、`MIN_WORD_REFS=1200`/`MIN_PATH_REFS=60`、
  `MIN_REPO_LINKS=1`），报错必须说清「哪一侧扫空了、先确认什么」；下限取真实值留余量而非精确值。
  关键取舍：不做「每个脚本必须写下限」的静态 meta 守卫——「下限」有两种正当写法（`MIN_*` 常量、
  `if not xs: sys.exit`），静态判定必然要维护一份豁免清单，而**动态变异才是判定这件事的正确方法**，
  所以把体检方法与结论写进 `docs/operations.md`「校验脚本自检」一节，让它可重复而不是变成脆弱的静态
  检查；也不把变异体检做成常驻脚本（它要修改被测脚本，进 CI 会写文件，失败时分不清「被测脚本坏了」与
  「变异手法不适用」）。五段反向验证各自独立全红（alerts 侧、面板 expr 侧、两种 ADR 写法各一侧、
  仓库链接侧）。
- M116 状态机文档的迁移表与后端白名单双向一致（ADR 0164）：`docs/state-machine.md` 开头自己写着
  「文档与代码不一致时以代码为准，并立即修正文档」，但没有任何东西检查这件事。状态迁移是**白名单**
  实现——每个状态枚举一张 `Map<X, Set<X>> ALLOWED`，未列出的迁移直接抛 `IllegalStateTransitionException`
  400，而文档那张表是同一份事实的手抄件：漂了构建全绿、文档站照常发布，读者拿到的是一张「按它做就会
  400」的状态图。首跑抓到两处真实缺口：`SubscriptionStatus` 文档只有 7 条迁移、**缺 `PAUSED` 的 3 条**
  （`ACTIVE → PAUSED` / `PAUSED → ACTIVE` / `PAUSED → CANCELED`，M46-1/ADR 0057 加的暂停与恢复从没进
  文档，读者会以为订阅只有四态、把 `PAUSED` 当非法状态拒掉，而暂停恰恰是「季节性停业」这类客户最常用的
  动作），`SettlementStatus` **整章缺失**（结算单 5 条迁移、以及「出账后能不能冲红」只存在于代码，
  而这正是「钱怎么出账」的主链）。新增 `scripts/check_state_machine_doc.py` 四段判定：R1 文档每条
  `当前→目标` 必须在该域 `ALLOWED` 里、R2 `ALLOWED` 每条迁移必须在文档表格里、R3「终态：A、B」必须恰好
  等于出边为空的状态集合、R4 每个带 `ALLOWED` 的枚举都要在 `SECTION_ENUM` 映射表且有章节。修法只动文档：
  订阅节补三条与语义说明（暂停冻结账期与出账、已出账单不扣款不消耗阶梯不转逾期 ADR 0058、恢复按暂停
  时长顺延），新增「结算单」一节（`DRAFT` 不直接出账、`SETTLED` 不能作废只能冲红、`REVERSED` 与 `VOID`
  都是终态）。关键取舍：不解析 ASCII 图（只校验机器可读的表格）；`PaymentMethodStatus` 无 `ALLOWED` 表
  （单条迁移靠 `revoke()` + `PaymentMethodTest`），列为例外但**例外必须自证**——枚举要在 core 真实存在、
  确实没有 `ALLOWED`、文档有章节，任一不成立就红；`SECTION_ENUM` 指向不存在的枚举、或指向既无 `ALLOWED`
  又不在例外表的枚举同样报出来，否则改个名字就能让整个域从检查里消失；六段反向验证各自独立全红
  （文档加一条不存在的迁移只红 R1、删一条只红 R2、终态漏一个只红 R3、映射表删一行只红 R4 覆盖、映射写错
  枚举名还额外报「core 里不存在」、把有 `ALLOWED` 的域塞进例外表红「例外必须撤销」）。
- M115 定时任务的键在 application.yml 有定义、默认值一致、文档覆盖（ADR 0163）：
  ADR 0143 只守「yml → 代码」，ADR 0144 只守**没写默认值**的占位符，`${yichen.billing.charge-cron:0 5 * * * *}`
  这种带默认值的写法两边都放过。后果不是跑不起来，而是**调不动、看不见**：20 个定时键里有 7 个
  （4 个 billing cron、1 个 ledger cron、1 个 payment cron、1 个 payment zone）在 `application.yml`
  里根本没有定义，运维想改「扣款任务多久扫一次」翻遍 yml 只看到 `billing.cron`，不知道还有
  `charge-cron`，只能设环境变量而键名得读 Java 源码才知道；同一个默认值还写在注解与 yml 两处，
  只改一边时行为取决于键最终有没有被定义（yml 有定义时注解默认值不生效，一旦某个部署删掉这一行，
  注解默认值立刻接管，任务时间悄悄变了）；16 个定时键里 11 个在 `docs/operations.md` 里一个字都没有。
  新增 `scripts/check_timing_config.py` 四段判定：R1 `@Scheduled` 引用的键在 yml 有定义、R2 注解默认值
  等于 yml 里 `${ENV:value}` 的 value、R3 形状（cron 6 段且日/周不同时给具体值、`*-ms` 正整数、
  zone 形如 `Area/City`）、R4 每个键都在运维文档出现且同一行内紧跟键名的表达式/毫秒值须与 yml 一致。
  yml 补 7 个键（默认值抄注解现值，行为零变化），`docs/operations.md` 新增「定时任务清单」20 行表格。
  关键取舍：不解析中文时间描述（「每小时第 5 分钟」不反推 cron，那正是 ADR 0159 的假差异来源），
  只比对文档里写出来的表达式；正面推翻 ADR 0143「不做反向」的取舍但收窄到 `@Scheduled` 这 20 个键
  （它们是运维必须能改的调度参数）；不把 cron 搬进 `@ConfigurationProperties`；五段反向验证各自独立全红
  （删 yml 键只 R1、改注解默认值只 R2、三处一起改 5 段只 R3、删文档表格行只 R4 覆盖、改文档取值只 R4 值）。
- M114 审计动作名在后端、前端、契约三方一致（ADR 0162）：审计日志是这套系统里唯一「事后追责」的凭据，
  动作名却是裸字符串，三处各自独立地提到它——后端 44 个 `ConsoleAuditRecorder.record(...)` 调用点
  （42 个不同动作）、前端 `AuditLogView.vue` 的 `ACTION_OPTIONS`（同一张表既当 `el-select` 筛选选项
  又当表格的中文标签）、契约 `AuditLogRow.action`（`type: string` + 一个 example）。前端只有 7 个标签，
  **其余 35 个动作在审计页显示原始串**（`SUBSCRIPTION_CANCEL`、`SETTLEMENT_REVERSE` 运营看不懂）；
  更实质的损失在筛选——`el-select` 是固定选项列表，**下拉里没有的动作根本筛不出来**，想查「谁取消过
  订阅」只能肉眼翻全表；反过来前端写了后端没有的动作就是死选项，选了永远返回空列表而页面不报错。
  新增 `scripts/check_audit_actions.py` 四段判定：R1 后端每个动作必须有前端中文标签、R2 前端标签表
  不许有死选项、R3 契约 `action` 的 enum 与后端动作集合相等、R4 动作名形状必须 `^[A-Z][A-Z0-9_]*$`。
  首跑报 36 处真实缺口（35 个缺标签 + 契约无 enum），补前端 42 项按业务域分组的标签、下拉加 `filterable`、
  契约加 42 值 enum；后端零改动（它本来就是事实来源）。关键取舍：不引入后端动作常量类（要动 44 个
  调用点，且不解决另两处）、标签表不抽公共文件、动作清单不抄进 `docs/api.md`（契约 enum 已是机器可校验
  的来源）。四段反向验证各自独立全红；新增 `AuditLogView.spec.ts` 3 例，把「未登记动作回退显示原始串」
  的降级行为固定下来。
- M113 路径变量按业务对象命名、`@PathVariable` 显式绑定（ADR 0161）：ADR 0160 守住了「契约与后端
  路径变量同名同序」，但当时明确只做了一半。契约里 `{id}` 出现 30 次，覆盖支付单、退款单、订阅、账单、
  套餐、API Key、Webhook 投递、人工结案标记共十种对象，读契约只能靠路径前缀反推——而 ADR 0160 的 R2
  管不了这件事，两边都叫 `id` 时它判定一致。另一处更隐蔽：79 处 `@PathVariable` 全是无参写法，绑定靠
  「Java 编译参数名 == 路径模板变量名」，这条链路只依赖 `maven.compiler.parameters=true` 一个开关，
  关掉后 Spring 启动照旧成功，第一个请求才抛 `Name for argument of type [java.lang.String] not specified`。
  做法：**只改模板变量名、不动 URL 形状**，对 HTTP 客户端完全无形。29 个方法按业务对象改名
  （`orderNo` / `refundNo` / `invoiceId` / `subscriptionId` / `planId` / `paymentMethodId` / `keyId` /
  `deliveryId` / `reviewId`），`components/parameters` 的 `PaymentId`、`RefundId` 同步；79 个
  `@PathVariable` 改显式命名，绑定不再读编译期参数名元数据。`scripts/check_path_variables.py` 从三段
  变四段，新增 R4：契约路径变量命中黑名单 `{id}` 即红——R2 只判「两边一致」，没有 R4 的话下一个新端点
  会顺手写 `{id}`。关键取舍：前端 102 处调用零改动（`${id}` 是函数形参不是模板变量）、测试 / e2e / SDK
  零改动（拼的是 URL 字面量，736 例一次通过）、`docs/api.md` 按契约原文归一化回查对齐，顺带修掉 46 处
  文档与契约不符。踩到的坑：`\bid\b` 会误伤 `revoked.id()`（`.` 与 `id` 之间仍算词边界），改成
  `revoked.reviewId()` 后编译报「找不到符号」，一处即止——机械替换后必须立刻编译。
- M112 路径变量在契约与后端不同名（ADR 0160）：ADR 0147 锁住了「方法与路径命中契约」、ADR 0159 锁住了
  query 参数，但两者在比对前都把路径模板 `{xxx}` 抹成 `{}`，名字从来没人管。契约写
  `/api/subscriptions/{id}/payment-methods`、后端写 `{subscriptionId}`，两边各自自洽、调用都能通，
  可同一份契约里 `{id}` 出现 30 次、覆盖支付单、退款单、订阅三种完全不同的对象，读契约只能靠位置猜。
  更危险的是它埋了一颗改名地雷：79 处 `@PathVariable` 全是无参写法，绑定靠「Java 编译参数名 ==
  路径模板变量名」，谁照着契约把后端模板改掉却忘了同步变量名，Spring 启动不报错、单测多半没覆盖这个
  端点，线上第一次请求才 500。新增 `scripts/check_path_variables.py` 三段判定（R1 后端内部模板 ↔
  `@PathVariable` 一一对应、R2 契约 ↔ 后端变量名序列相等、R3 契约内部模板 ↔ `in: path` 参数），
  CI 加在 query 参数校验之后。关键取舍：不做「前端占位个数」判定——归一化路径相等即段数相等，
  占位个数必然相等，这条判定恒等，写一条永真的守卫比不写更糟；`$ref` 到 `components/parameters`
  必须展开（首版没展开，一次性报了 10 处假差异）；不做路径变量语义化重命名，另开一期。
  修掉 2 处真实缺口：契约 `/api/subscriptions/{id}/payment-methods` 的 GET 与 POST 改为
  `{subscriptionId}` 与后端对齐，`docs/api.md` 同步。R1/R3 存量全绿；四段反向验证全红。
- M111 GET 的 query 参数在契约、后端、前端三处对不上（ADR 0159）：ADR 0152 只守住了写操作的请求体，
  GET 的过滤条件走 query 参数、一直没有守卫。同一个过滤条件写在契约的 `parameters`（对 SDK 与第三方的
  承诺）、后端 `@RequestParam`（真被读取的名字与必填性）、前端 `http.get` 的 `params` 键（真发出去的名字）
  三处，三种漂移都不让构建失败：后端单方面改名而契约与前端不动，Spring 认不出 `size`、静默按默认值处理，
  分页永远停在 20 条且页面不报错；前端把 `page` 写成 `pageNo`，翻页永远停在第一页；契约 `required: true`
  而后端其实有 `defaultValue`，接入方被文档逼着多传无用参数，反过来则第一次调用就 400。新增
  `scripts/check_contract_query_params.py` 三段判定（R1 契约 ↔ 后端名字与必填性双向相等、R2 契约声明的
  参数必须真有人读、R3 前端发出的键必须落在契约里且契约必填的一个不漏），CI 加在控制台门禁校验之后。
  关键取舍：不比类型（`format: date` 与 `LocalDate`、TS `string` 无可靠映射）、路径变量名归一化
  （`{id}` vs `{subscriptionId}`）、`defaultValue` 等价于「可不传」、`@RequestParam` 后跟
  `@DateTimeFormat` 时须剥掉后续注解再取变量名、三元 `params: flag ? {...} : undefined` 只取会发出去的
  那一支。首跑契约 43 个操作 / 119 个参数、后端 43 个方法、前端 55 个 GET 调用三处已完全一致，存量零改动；
  修掉的是解析器自己的四类假差异（叠注解漏读 8 处、`defaultValue = "0"` 把字符串当参数名 27 处、三元
  `params` 取不到对象、内联类型跨行把 `number` 当键），五段反向验证全红。后端与前端源码零改动。
- M110 控制台的菜单入口、路由门禁与后端角色三方对不上（ADR 0158）：「只给平台管理员」分别写在
  路由的 `meta: { admin: true }`、`ConsoleLayout.vue` 的三组菜单与 `ConsoleSecurityConfig` 的规则序列里，
  没有任何构建会比对它们。菜单把管理员页面放进商户可见组，商户点进去地址栏闪一下就被静默重定向回
  支付单列表；页面挂在商户可见路由上却调用管理员专属接口，商户填完表单点提交才收到「无权访问」——
  这一次动作已经白做。首跑就抓到一处真实的：差异工单页整页对商户开放，页头「批量处理」按钮没有按
  `isAdmin` 收起，而后端 `POST /api/console/reconciliation/tickets/resolve` 只给 `PLATFORM_ADMIN`（ADR 0073），
  商户勾几行、写完处理说明、点确认就是 403。修复：八处缺口（5 个页面的 8 个函数）统一补函数体首行
  `if (!auth.isAdmin) return` 做纵深防御，差异工单页另把入口按钮按 `isAdmin` 收起，前端补 2 例 spec
  （商户看不到入口、即使直接调 `submitResolve` 也不发请求）。新增 `scripts/check_console_route_guard.py`
  分三段判定（商户菜单项 ↔ 路由门禁 ↔ 后端角色；按顺序取第一条命中规则，自带 Spring `*`/`**` 段匹配，
  守卫只认 `isAdmin`），CI 加在控制台请求体校验之后。后端零改动。
- M109 契约的必填与前端类型的可选性对不上（ADR 0157）：契约说「这个键一定在」、前端
  `field?` 说「这个键可能不在」，一致时没问题，不一致时两种方向都静默——前端标可选会导致
  上游真坏了页面只显示占位符，前端当必填会导致真机一缺字段就 `TypeError`，而单测全 mock 掉
  `http`、lint / build / 契约守卫四道关卡全绿。首跑修掉契约漏列 `required` 16 处
  （`PaymentDetail.merchantId`/`refunds`、`Invoice.kind`、月度对账单与月报的六处可空字段等）、
  契约缺 `nullable` 3 处（`PaymentDetail.provider` 在 `CREATED` 未路由时为 null，两处
  `merchantName` 是 `orElse(null)`）、前端过保守 1 处（`SubscriptionDetail.trialEnd` 实际
  `NOT NULL`）。新增 `scripts/check_contract_required.py`（复用 M103 的同名结构口径，
  `required`/`nullable` 与 `?`/`| null` 分两维判定），CI 加在契约枚举校验之后。
- M108 契约里的状态枚举与后端状态域对不上（ADR 0156）：`docs/openapi.yaml` 是 SDK 与第三方对接的
  唯一承诺，后端新增状态而契约没同步，SDK 反序列化直接抛未知值、文档教的取值是旧的；契约里某字段
  只写 `type: string`，使用方看到的是无约束自由字符串。首跑实测退款状态完全没有 enum
  （`Refund.status`、`RefundDetail.status`），已补 `RefundStatus` schema（4 值）并把两处收紧成 `$ref`，
  顺带把 `PaymentBrief.status` 收到 `PaymentStatus`。新增 `scripts/check_contract_enums.py` 复用
  状态域注册表，只用来源精确的域比对（相等认领 / 真子集报漏值 / `required` 域必须在契约里有完整枚举），
  有意只开放一部分须在 `EXEMPT` 里写理由且豁免不命中即失效；CI 加在状态标签校验之后。
- M107 后端状态取值与前端状态标签对不上（ADR 0155）：后端状态有枚举与字符串常量两种形式，控制台展示
  只有 `format.ts` 的 `STATUS_LABELS` 加若干页面局部标签表——新增一个状态前端漏加键，页面直接把
  `PAST_DUE` 原始值印出来；前端键拼错（`PAYED`），标签永远匹配不上；页面局部表只写一部分，其余状态裸奔；
  `STATUS_CLASSES` 有标签表没有的键，颜色永远不生效。新增 `scripts/check_status_labels.py` 维护状态域
  注册表（`enum`/`literals` 两种提取规则、`required`/`advisory` 两档覆盖、`exclude` 豁免须写理由且失效即报错），
  四条规则双向校验并对以 `LABEL(S)` 命名的局部表查「真子集即漏状态」；守卫 14 域 / 40 值 / 50 前端键 /
  5 局部表。首跑 19 域、13 个 `required` 共 47 个取值、61 个前端键、12 张局部表全部对齐；CI 加在
  docs job 的 label 名校验之后。
- M106 告警与面板用的 label 名不可溯源（ADR 0154）：ADR 0141 守住了指标名，但 selector 里的 label 名
  没人看，而 PromQL 对不存在的 label **只返回空集、不报错**——面板写 `{state="DEAD"}` 而代码注册的是
  `.tags("status", status)`，面板永远空白；告警写 `retriable="true"`，告警永远不响；反方向把代码 tag
  改名，面板里的旧 label 也不会让任何构建失败。新增 `scripts/check_metric_labels.py` 按指标收集
  注册 tag 键，逐个校验 `metric{label=…}` 与聚合子句里的 label，白名单只放 `job`/`instance`/`le`/
  `quantile`/`__name__`；CI 加在 docs job 的指标名校验之后。
- M105 配置类字段与 application.yml 的键不成对（ADR 0153）：ADR 0143 只守了「yml → 代码」，
  反方向没人看——`@ConfigurationProperties` 的字段在 yml 里没有对应键时，Spring 拿字段初始化器（或 Java
  隐式默认值）活着、**不报任何错**。实测 `yichen.ledger.integrity.enabled` / `scan-limit` /
  `alert-threshold` 三个键在 `application.yml` 里全缺，而 `docs/operations.md` 早已写着
  「巡检默认关闭（`yichen.ledger.integrity.enabled=false`）」，运维照文档改 yml 改不动。
  新增 `scripts/check_config_properties.py` 按注解前缀递归展开字段，校验「字段 → yml 键存在」
  「字段默认值 ↔ yml `${ENV:默认}` 一致」「同前缀只许一个 `@ConfigurationProperties` 类」，
  并咬合 ADR 0143 的口径（前缀下的非字段键必须被 `@Value` 精确读到）；补 yml 三键（默认值与代码一致，
  行为不变）；CI 加在 docs job。
- M104 控制台写操作请求体三方不一致（ADR 0152）：`@RequestBody` 绑定 record 时 Spring 对不认识的键**直接忽略**
  ——前端把键名写错、或契约文档与后端 record 叫法不同，HTTP 全绿、页面提示成功、后端字段是 `null`。
  新增 `scripts/check_console_request_fields.py` 以「方法 + 路径」为锚点对齐前端发出的键、契约 schema 字段、
  后端 record 组件三方（不猜类型名），并支持 `required: false` 的可选体与写明理由的显式豁免（豁免未命中差异即报失效）；
  CI 加在 console job。首跑 3 处核完为 0 处真实缺陷，同时修掉脚本自身两处解析错误
  （GET/DELETE 的 axios config 被当成请求体、换行分隔的对象类型只取到首键）。
- M103 控制台前端类型与响应契约字段不一致（ADR 0151）：前端 270 例单测全量 mock 掉 `http`（返回测试自己按 TS
  类型手写的对象）、`vue-tsc` 只校验前端自洽、`OpenApiContractTest` 与 M94 / M99 只比「路径 + 方法」，
  于是「后端返回了契约没写」「契约写了前端没写」「前端靠 `extends` 带上后端不返回的字段」三种漂移四道关卡全绿、
  线上取字段拿到 `undefined`。首跑抓到 3 处真实缺陷：`Invoice` 缺 `kind`、`LedgerIntegrityFinding` 缺
  `redundantEntryNo` 与 `entryNos`、`PaymentDetail` 缺 `refunds` 与 `merchantId`；前端 `PaymentDetail` 原本
  `extends ConsolePayment`，把列表行才有的 `manualReview` 带进了详情（后端不返回），已改为显式 12 字段。
  新增 `scripts/check_console_types_contract.py` 守住同名结构的字段双向一致，CI 加在 console job。
- M102 ADR 索引乱序（ADR 0150）：`docs/adr/index.md` 是 ADR 的唯一导航入口（单篇不进 `mkdocs.yml` 的 nav），
  而 `mkdocs build --strict` 只校验 nav——索引行漏加、文件名手抄错、顺序乱、编号断号、正文 `ADR NNNN`
  交叉引用失效全都不影响构建。首跑抓到 149 行里 10 处乱序（0092 在 0093 之后、0127–0136 整段倒序堆在
  0145–0149 之后、0120 掉到末行），已按编号重排；新增 `scripts/check_adr_index.py` 守住双向一致、顺序、
  断号、状态取值与 1186 处交叉引用，CI 加在 docs job。
- M101 发布坐标不一致（ADR 0149）：`README.md` 的镜像地址写成 `ghcr.io/rock/…`、`SECURITY.md` 的漏洞
  报告入口写成 `github.com/rock/…`，而本仓库是 `limengcanyu/yichen-pay`——照文档 `docker pull` 会 404、
  安全报告会落到不存在的页面，而 CI 四个 job 与 Release 一直全绿。两处已改为本仓库地址，并加
  `scripts/check_release_coordinates.py` 守住 `Dockerfile` 的 `APP_VERSION` 默认值 == 根 pom 版本、`release.yml`
  必须把标签解析出的版本传给 `APP_VERSION`、sdk 派生的 jar 名与 Release 资产两处一致、文档里的 `ghcr.io` 与
  `github.com/*/yichen-pay` 必须等于 `git remote` 解析出的仓库（不写死 owner，仓库改名时脚本跟着走）。

### 新增

- M100 观测栈内部的六处引用必须互相咬得上（ADR 0148）：`deploy/observability/` 与 `docker-compose.yml` 之间全靠字符串
  引用——面板 `datasource.uid` → provisioning 的 uid、数据源 `url` 的 `host:port` → compose 该服务的容器端口、面板供给
  `path` → grafana 卷挂载与宿主 JSON、`--config.file` 与 `rule_files` → prometheus 卷挂载与宿主文件、`prometheus.yml`
  的 `${ENV}` → 该服务的 `environment`、告警与面板的 `job="…"` → 抓取 `job_name`。写错任一处都是静默的：compose
  `--profile observability up` 成功、容器都 Up、`promtool check rules` 只看语法、`promtool test rules` 用的是测试文件里
  **伪造的序列**（`job` 标签由测试自己写）、`mkdocs` 与 Java 测试都不碰这层——表现只有「面板一片空白」或「应用真的挂了
  而 `up{job="yichen-pay"} == 0` 永不触发」。新增 `scripts/check_observability_wiring.py`（纯 stdlib：行级解析
  compose/provisioning + `json` 读面板），六条判定各报后果，另有五条守卫。开发中踩到同型坑第六次：`environment:`
  子项缩进 6 空格，首版按 4 空格解析导致误报。反向验证十处：九红一处无效（面板 `datasource` 是多行 JSON，单行 `sed`
  没命中）。CI 加在 docs job 的 compose 校验之后。
- M99 控制台前端调用的「方法 + 路径」必须一起命中契约（ADR 0147）：收口 ADR 0142「不做什么」第 1 条。
  ADR 0142 只查路径存在性，于是 `http.get` 打到一个只声明了 `post` 的路径上时，前端 270 例单测（全 mock `http`）、
  `lint` / `format:check` / `build`、M94 的契约守卫、后端 `OpenApiContractTest`（比的是「控制器映射 ↔ 契约」，
  两边都是 `POST`）四道关卡全绿，真机点页面是 405。`scripts/check_console_api_paths.py` 从「路径集合」升级为
  「(方法, 路径) 二元组集合」：契约侧按行扫描 `^  (/api/…):$` 与 `^    (get|post|put|patch|delete):$` 建立
  `{路径: {方法}}`，前端 `http.<verb>` 的 verb 大写后与之配对；路径不存在与路径存在但方法不对分别报错。新增
  **「每条路径至少一个方法」守卫**——实测把 `^    get:` 的缩进改掉后，第一版会把 56 处报成「只声明了 （空）」，
  等于把解析器的锅甩给前端。这条不是理论缺口：`/api/console/plans`、`.../plans/{id}/prices`、`.../settlements`、
  `.../reconciliation/statements` 都是 GET/POST 成对，把写当读不是「换个接口」而是权限、CSRF 豁免与审计留痕全变。
  首跑 `103 处调用 / 103 个二元组 / 91 个路径 / 契约里控制台 104 个操作`，零误报。反向验证四处全红。CI 步骤改名。
- M98 compose 与 application.yml 的默认值必须一致（ADR 0146）：同一条配置在两处各写一遍默认值，不一致时
  `spring-boot:run` 与 `compose up` 行为不同、两边测试都绿，问题只在「本地复现不出来」时暴露。
  `scripts/check_compose_env.py` 加第二段：只比较「compose 是 `${同一变量:-默认值}` 且 yml 有
  `${同名:默认值}`」这一形态，字面量（`DB_URL` 等）与 `${OTHER:-x}` 只计数不比较；嵌套默认值先用
  括号配对扫描 + 递归展开再比（首版正则会在第一个 `}` 截断、把 `YICHEN_GATEWAYS` 误报成漂移）。
  故意的差异必须在上一行写 `# compose-default-ok: 理由`，理由为空不算豁免，标了豁免但两边其实一致
  报「多余的标记」以防标记腐烂。首跑即抓出真实的那一处：`YICHEN_DEV_ENDPOINTS_ENABLED` yml `false` /
  compose `true`，已加豁免注释。反向验证五处全红。CI 步骤不变（复用 M97 那步）。
- M97 docker-compose.yml 给 app 设的环境变量必须被配置读到（ADR 0145）：一条配置要穿过 `yml 的
  ${NAME:默认值}` → `compose 的 environment` → `容器进程环境` 三跳，前两跳已有门禁（M95/M96），
  **中间这跳没人守**。compose 把 `YICHEN_API_KEY` 拼成 `YICHEN_API_KYE` 后：容器照常启动、
  `/actuator/health` 照常 UP、yml 占位符取到空默认值，`ApiKeyFilter` 判定密钥为空——**API 鉴权
  被静默关闭**，而 `docker compose config` 与全部 CI 步骤都不报。新增 `scripts/check_compose_env.py`：
  只取 `app` 服务的 `environment`（`postgres` 的 `POSTGRES_*`、`observability` profile 的变量不进
  Spring 环境），每个变量名必须作为 `${NAME}` 出现在 `application*.yml`；只做 compose → yml 单向；
  映射与 `- NAME=value` 两种写法都认，三条空集守卫。当前 18 个变量全部命中 68 个占位符，零既存问题。
  CI `docs` job 加一步。反向验证四处三红一绿：拼错 `YICHEN_API_KYE`、新增孤儿变量、列表写法仍 OK、
  服务改名触发守卫。
- M96 无默认值的占位符必须在 application.yml 里有定义（ADR 0144）：收口 M95「刻意不查反向」留下的缺口。
  `${yichen.x}` 这类**不写默认值**的占位符，在 yml 里缺这个键时不是静默失效，而是应用**启动直接崩**
  （`Could not resolve placeholder`），失败点还落在起 `@SpringBootTest` 上下文或起容器的时候。
  `scripts/check_config_keys.py` 扫占位符时多看匹配结束的下一个字符：紧跟 `}` 说明没默认值，这类键
  要求出现在 `application*.yml` 的叶子键里（叶子才可能有值）；`${yichen.x:}` 的空默认值算已定义——
  键已在 application context 里、启动不会崩，环境变量只影响取值。两条检查共用一个脚本、一条 CI 步骤，
  但失败信息分两条（孤儿键修法是删 yml 或加读取点，裸键修法是补 yml 定义）。当前只有
  `yichen.stripe.secret-key` 与 `yichen.stripe.webhook-secret` 两个裸键，都绑在 `${STRIPE_*:}` 上，
  零既存问题、属提前量。反向验证三处两红一绿：改 `@Value` 键名并去掉默认值报出具体键、从 yml 删掉
  `secret-key` 一行报出精确键名、给裸键补空默认值后裸键计数从 2 变 1。
- M95 application.yml 里的每个配置项都必须有代码读它（ADR 0143）：Spring 对「yml 写了没人读」完全沉默
  ——键名拼错后 `@Value` 的默认值接管，`@ConfigurationProperties`（未加 `@Validated`、`ignoreUnknownFields`
  默认 `true`）把没对上的键直接忽略，运维改了 yml、重启、行为没变且没有一行日志。新增
  `scripts/check_config_keys.py`：扫 `application*.yml` 的 `yichen.*` 叶子键，要求每个键能被三种读取形态
  之一解释——任意位置的 `${yichen.x}` 占位符（含嵌套，覆盖 `@Value` 与 `@Scheduled`）、
  `@ConditionalOnProperty`（`prefix` + `name` 拼接）、`@ConfigurationProperties(prefix)` 下逐段对字段；
  两边都做 camelCase → kebab 归一化（relaxed binding 两种写法都合法），并沿用空集守卫（yml 扫不到 /
  Java 扫不到都直接 FAIL）。**只做 yml → 代码一个方向**：多数占位符键在 yml 中并不出现、靠默认值活着，
  反向校验会逼着抄第二份真相。当前 61 个 yichen 叶子键全部可溯源、零孤儿，属防回归门禁而非修 bug。CI
  `docs` job 加一步。反向验证六处：yml 拼错、yml 新增孤儿键、**Java 侧键改名而 yml 没跟**、两条空集守卫
  全红；camelCase 正向通过；另如实记一条无效验证（`@ConfigurationProperties` 的层级错误查不出）。
- M94 控制台前端调用的接口路径必须命中契约（ADR 0142）：`OpenApiContractTest` 自 M5-1 起守「控制器映射
  ↔ 契约」双向相等，但**前端这一跳没人守**——`console.ts` 里 103 处 `http.get/post/...` 的路径是手写
  字面量，前端 270 例单测全部 mock 了 `http`，后端改了路径而前端没跟，`test` / `docs` / `console` /
  `docker` 四个 job 全绿、上线才在浏览器里 404。新增 `scripts/check_console_api_paths.py`：前缀从
  `http.ts` 的 `baseURL` 读（不写死），扫 `src/api/*.ts` 全部调用的首参，把 `${encodeURIComponent(id)}`
  与契约的 `{invoiceId}` 都归一化成 `{}`，要求拼上前缀后命中 `docs/openapi.yaml` 的 `paths`；只做
  「前端 → 契约」一个方向，不查方法与路径的搭配、不查参数与 body、不查语义。第一版正则用 `<[^>]*>`
  遇到 `PageResult<T>` 的 `>>` 回溯失败，103 处只抓 91 处而输出仍是 `[OK]`（12 个分页接口静默漏检），
  改成「吃到第一个左括号」后全抓，并加了「一个都没扫到 / 一个都没解析到即 FAIL」的空集守卫。CI
  `console` job 在 `npm run build` 之后加一步。反向验证四处全红，一处无效如实记录（改成另一个真实存在
  的路径仍通过，这是「只查存在性」的边界）。
- M93 告警与面板引用的指标名可溯源到注册点（ADR 0141）：PromQL 对不存在的指标不报错、只返回空集，
  所以指标在 Java 侧改名或删除后，告警会**静默不再触发**、面板画空线，而 `promtool check rules`（只校
  语法）、`promtool test rules`（用的是测试文件里伪造的序列，不知道生产代码注册了什么）、`mkdocs build`
  与任何 Java 测试都不会失败；M88 的 `yichen.lock.timeouts` → `yichen_lock_timeouts_total` 这层
  Micrometer → Prometheus 映射此前全靠人脑。现在新增 `scripts/check_metric_names.py`：扫源码里的
  `Counter`/`Gauge`/`Timer`/`DistributionSummary.builder("字面量")` 当指标字典，要求 `alerts.yml` 与面板
  `expr` 里每个 `yichen_*` 都能溯源；比对前剥 `_total`/`_created`/`_sum`/`_count`/`_bucket` 等类型后缀，
  所以裸名与带后缀的写法都接受（PromQL 允许裸名查 Counter）。只扫 `expr` 与非注释行，只查「引用必须
  存在」一个方向。CI docs job 在一致性检查后再加一步。反向验证四处全红，含最关键的一条：Java 侧指标
  改名会让告警引用立刻失配。

- M92 告警规则、语义测试与运维文档的一致性自检（ADR 0140）：一条告警在仓库里有四处落点——规则
  `alerts.yml`、语义测试 `alerts_test*.yml`、`docs/operations.md` 的处置表、Grafana 面板里的 `yichen:` 引用，
  全靠人工同步。`promtool check rules` 只看语法、`promtool test rules` 只看**已经写了的**规则，两者都不会因为
  「新增告警没写测试」「删告警没改文档」「改名只改一半」失败，文档表格与面板引用此前完全无人守护。现在新增
  `scripts/check_alert_coverage.py`（无第三方依赖），校验每条 `alert` 在测试文件里有 `alertname` 断言、在处置表里
  有一行，每条 `record` 在记录规则表里有一行，面板所有 `expr` 引用的 `yichen:` 序列都真实存在；反向也查，
  测试 / 文档 / 面板里出现 `alerts.yml` 没有的名字同样报错。脚本只做名字级覆盖，值与语义仍归 `promtool
  test rules`；CI 的 docs job 在 promtool 之后加这一步。反向验证五处全部如期变红（新增告警不写测试文档、
  测试里断言全部改名、文档表少个字母、面板改引不存在的记录规则），还原后转绿。

- M91 阈值也是记录规则、告警规则测试全覆盖（ADR 0139）：M90 把窗口与聚合收敛了，但阈值 20 仍是两处
  （告警判定 + 面板参考线），规则测试也只有一条样例。现在新增 `yichen:lock_timeouts:threshold = vector(20)`，
  告警改判 `yichen:lock_timeouts:10m > scalar(yichen:lock_timeouts:threshold)`、面板 B 读同一条序列——
  **窗口、聚合、阈值都只剩一处**，剩下的一处是面板 `fieldConfig.thresholds` 的 20（Grafana 阈值不能引用
  查询结果），它只决定曲线颜色、不决定是否告警。`scalar()` 是四种写法实测后的结论：`A > B` 按标签全等匹配
  得到空集（语法合法但**告警永远不响**）、`A > on() B` 把结果标签裁剪成 on 列表（`zone` 丢失）、
  `A > ignoring(zone) B` 因多个 zone 撞同一条阈值报 many-to-one，只有 `scalar()` 标签完整。测试从 1 条扩到
  14 条全覆盖，每条「不满足为空 + 满足且过 `for` 后触发且标签齐」，按形态分四组（`for` 持续时间 /
  `enabled` 前置 / 秒数阈值 / `increase` 窗口与阈值）；`for: 26h` 的巡检盲区规则单独放
  `alerts_test_long_for.yml`，因为 test case 级 `interval` 不改采样间隔（实测：写 `interval: 1h` 后样本仍按
  文件级 1m 采样，2h 时已过期），只能靠文件级 `evaluation_interval: 1h` 把 1560 轮降到 27 轮。
  CI 一次跑两个测试文件。反向验证三处都被拦住：窗口 `[10m]`→`[1h]`、删掉 `enabled` 前置、阈值
  `vector(20)`→`vector(30)`。已知限制：面板上色仍是第二处（只影响颜色）、`scalar()` 在阈值缺失时静默失效、
  14 条文案钉进 `exp_annotations`（改文案必须同步改测试）、`promtool test rules` 不检查覆盖率
- M90 锁超时口径收敛到记录规则、规则可被测试（ADR 0138）：ADR 0137 自己留下「阈值 20 和窗口 10m 在
  `alerts.yml` 与面板 JSON 各写一遍，改一处忘另一处」的限制，而窗口是最容易被凭印象写错的部分
  （`[5m]` 与 `[10m]` 差一倍，在面板上只是曲线矮一半）。现在新增记录规则
  `yichen:lock_timeouts:10m = sum by (zone) (increase(yichen_lock_timeouts_total[10m]))`，
  告警改判 `yichen:lock_timeouts:10m > 20`、面板改画同一条序列——**窗口与聚合只剩一处**；阈值仍是两处
  （告警判定 20、面板参考线 20），但面板那条降级为纯视觉参考，`description` 与运维文档都写明「判定唯一
  来源是 `alerts.yml`」（把阈值也编码进规则能让数值只剩一处，代价是表达式从 `> 20` 变成 `== 1`，读规则的人
  再也看不出「超过多少」，不划算）。另一半是更根本的问题：规则文件从 M29 起一直没被测试过，
  `promtool check rules` 只校语法——窗口写错、阈值少一个 0、`for` 从 `5m` 变 `0m` 全都能过。新增
  `deploy/observability/alerts_test.yml`，用 `promtool test rules` 喂合成序列断言：每分钟 +1 时记录规则给 10
  且告警不触发；每分钟 +3 且三个 `target` 同 `zone` 时按 zone 求和（console 60 / recovery 30），
  告警在 `for: 5m` 满足后触发并带 `zone` 标签。不测 20/21 边界：`increase()` 对窗口首尾外推，边界结果取决于
  样本相位而非规则逻辑。CI 的 `docs` 任务新增「规则语法」「规则语义」两步，镜像固定 `prom/prometheus:v3.17.0`
  （与本地、compose 同版本，避免本地绿 CI 红）。反向验证：窗口改 `5m` → 记录规则期望值失败、阈值改 `30` →
  告警不再触发，两处都被测试拦住。已知限制：阈值仍两处、`alerts.yml` 名字比内容窄（也装记录规则）、
  规则测试测不到真实抓取、重启后新序列要等一个窗口才有值
- M89 锁超时的面板收口与测试容器归属（ADR 0137）：M88 有计数与告警，但告警只说「总量过线」，
  「现在多少、哪个 zone、是不是在恶化」要人手敲 PromQL——而且容易敲成 `[5m]`/阈值 10，得出「面板没超、
  告警却在响」。现在总览面板加第 9 格「等锁超时（10 分钟增量）」：`sum by (zone)
  (increase(yichen_lock_timeouts_total[10m]))` 与 `YichenLockTimeouts` 同指标同窗口，阈值线 `vector(20)`
  虚线；用 `increase` 不用原始计数器（重启归零会让曲线掉 0 像「自己好了」）；只按 zone 拆不按 target 拆
  （三条线一屏可扫，`recovery` 长期非零＝卡单不收敛）。已知限制：阈值在规则与面板各写一遍、多实例求和、
  面板只在 observability profile 下可见。附带工程债：集成测试容器加 `io.yichen.project=yichen-pay` 标签，
  清理改按标签过滤，不再用全机级 `label=org.testcontainers=true`（本机多仓并行会误删别的仓的容器），
  本仓临时库统一 `yichen-pay-` 名字前缀
- M88 锁等待超时的计数与告警（ADR 0136）：ADR 0134 / 0135 加了三处等锁上限却没有计数——补偿任务的 WARN
  混在几千行日志里，「跳过两张」和「跳过五十张」长得一样；控制台的 409 被前端消化成 toast，服务端不留痕。
  而锁超时的价值在**频率**：偶发是撞上，持续是有事务长期持锁（忘了提交，或把渠道 HTTP 调用包进了事务），
  `recovery` 侧每轮都超时意味着卡单永不收敛。现在计数器 `yichen.lock.timeouts` 带 `zone`
  （`api` / `console` / `recovery`，按驱动方分——三者处置不同）与 `target`（`payment` / `refund` / `unknown`，
  红冲按「支付单 → 退款单」试时类型未知不猜），基数固定 5 组；计数点放在
  `app.lock.StatementLockTimeout.translate`，所有上限都从这里过，且只在命中 SQLState `55P03` / `40P01` 时
  计数（否则「连接断了」也算成一次锁等待）；`completeRefund` / `doCompleteRefund` 加 `LockScope` 参数，
  同一条回写路径靠调用点区分 `API_REFUND` / `RECOVERY_REFUND` / `CONSOLE_REFUND`；新增告警
  `YichenLockTimeouts`（`increase(yichen_lock_timeouts_total[10m]) > 20`、`for: 5m`、warning）。不记录
  「谁在占着」——需 `pg_locks` 联查，属运维视角。已知限制：进程内累计重启归零（故用 `increase`）、
  只统计放弃不统计慢等、多实例各自求和、阈值不区分 zone
- M87 退款卡单重放的等锁上限（ADR 0135）：ADR 0134 的排除清单漏了「本地定时器」这一类驱动方。
  退款补偿任务每 60 秒扫一次卡在 `PROCESSING` 的退款单，回写时要锁退款单行，而这一行同时被退款补账争；
  在此之前它是无限等的——一张被占住的单能让整轮调度挂在 `SELECT … FOR UPDATE` 上，下一轮不会开始，
  其它卡单一起等，线程还握着一个连接。现在把 M86 的 `SET LOCAL` 与 SQLState 判断抽成
  `app.lock.StatementLockTimeout` 复用（`LedgerTargetLock` 改委托），退款回写锁前加
  `yichen.refund.lock-timeout-ms`（默认 3000），补偿任务跳过被占的单继续下一张，手动重放把冲突交给
  调用方（409）。同时立了判据替代特例清单：等待上限加在「谁在等」这一侧，看这次等待有没有上游超时
  兜底——人点的、本地定时器的要加，外部渠道驱动的回调不加。结算出账不加：它走乐观锁 `version`，
  根本不持行锁（上一轮那条待办是按名字猜的，已撤回）
- M86 人工入口的等锁上限（ADR 0134）：PostgreSQL 的 `lock_timeout` 默认是 0（无限等），而控制台补账、
  红冲都要先锁业务单行。占着这一行的可能是另一个管理员、一个慢的结算事务，或者同一个管理员重复点击，
  每一个都占着一个 HTTP 线程和一个数据库连接——一张单的行锁能把连接池吃光，升级成整个控制台不可用。
  现在 `LedgerTargetLock` 在任何加锁语句之前执行 `SET LOCAL lock_timeout`（默认 3000ms，
  `yichen.console.ledger.lock-timeout-ms`，`<=0` 关闭），超时与死锁按 SQLState `55P03` / `40P01`
  翻成 409「该单据正被另一个操作占用，请稍后重试」，不自动重试。回调路径不加这个上限：它的等待语义
  该由渠道超时决定，本地提前放弃只会让渠道重试更多次。用 `SET LOCAL` 而不是 `SET`——连接池复用连接，
  会话级参数会泄漏到后面毫不相干的查询上
- M85 红冲参与业务单行锁（ADR 0133）：ADR 0127 把补账与回调放到同一把业务单行锁下，但自己留了口子——
  红冲不参与这把锁。漏记窗口是：人工凭证已提交 → 管理员红冲（未提交）→ 回调在锁内读到人工凭证仍生效、
  跳过 `JE-PAY-` → 红冲提交；账上归零，钱确实到了，而这次回调不会再来。现在抽出 `LedgerTargetLock`
  （补账与红冲共用，`lockByOrderNo` 按「支付单 → 退款单」尝试、都找不到返回 `false` 让孤儿凭证照常冲），
  红冲改 `@Transactional` 并固定顺序「业务单行 → 凭证行」，与补账、回调同向不死锁。同源的第二处修补是
  「并发红冲静默成功」：判断原来在锁外，两个管理员同时点，一张写成功、另一张被主键 `ON CONFLICT DO NOTHING`
  吞掉还回 200；凭证行锁把它关进锁内。**凭证行锁的范围经实测收窄**——同单凭证两把锁互为冗余，它不可
  替代的只有孤儿凭证。已知限制：不改变「回调先、红冲后」的结果（账上归零、缺口台账重新暴露、人工再补，
  这是人判断补错之后的正确结果，程序不该替人补自动凭证）
- M84-3 结算凭证纳入 `subject_no`（ADR 0132）：ADR 0128 把凭证身份落在 `subject_no` 上，但结算出账
  （`JE-SETTLE-`）与冲红（`JE-UNSETTLE-`）留空，理由记的是「批次号与业务单号不是一个体系」。留空带来三处
  不一致：「按单取凭证家族」对结算批次要另走 `settlement_batch.journal_entry_no` 反查；孤儿扫描只剩结算
  两支还在 `substring` 剥号；读表的人看到空列会以为结算凭证没有归属。现在 `SettlementPosting` 的两处构造
  都传批次号，这一列的语义放宽为「凭证归属的单据号」——支付单、退款单、结算批次同列，**类型仍由凭证号
  前缀判断，不加 `subject_type`**（前缀有六种组合，加类型列就等于多一份必须与它保持同步的冗余枚举，
  漂移的后果是「按错了表去 join」这类静默错误）。V37 只回填 `subject_no IS NULL` 的存量行，可重复执行，
  已有归属一个字不动；回填不校验剥出的批次号是否还在，批次被删正是孤儿扫描要报的账。孤儿扫描的结算
  两支改成与人工补账支同构的 `COALESCE(je.subject_no, substring(...))`：列优先、剥号兜底，历史未覆盖的行
  也不会因为列空而漏报。**不动 join 条件**——`settlement_batch.journal_entry_no` 是「这笔出账写了哪张
  凭证」的事实来源，`subject_no` 是归集索引，两套口径刻意并存
- M84-2 巡检行的凭证下钻（ADR 0131）：ADR 0129 的已知限制里写着「需要下钻时走
  `/api/console/ledger/entries/{entryNo}`」，而这个端点**从未存在**——限制被记在了一张不存在的门牌上。
  三个场景在等它：M84-1 的重复入账只覆盖「各记一次」，三条以上仍归 `AMOUNT_MISMATCH`，页面上只有一个
  合计金额，看不出是三张叠出来的；补账孤儿按单归集后一行背后可能是 `#1` `#2` `#3`，运营要红冲得先知道
  冲哪张；`AMOUNT_MISMATCH` 的「哪张记错了」必须看分录（两笔 199 与一笔 398 在合计上完全一样）。
  `LedgerIntegrityFinding` 加 `entryNos`，由六支巡检 SQL 的 `STRING_AGG(DISTINCT je.entry_no, ','
  ORDER BY je.entry_no)` 一次带出、Java 侧拆开；新增批量端点 `GET /api/console/ledger/entries?entryNos=`，
  一次取回每张凭证的借贷合计、`reversed`、`reversible` 与 `lines` 分录明细。**批量而不是单张**：一行通常
  2–3 张凭证，单张端点会打成一串串行往返，而 ADR 0129 引用的单张地址本身就不存在。
  **参数必须整体 URL 编码**：补账重补的凭证号带 `#`，不编码会被当成 fragment 分隔符，`#` 之后的号连同
  后续逗号项一起静默丢失——这条是写集成测试时踩出来的，已写进 ADR 与接口说明。`reversible` 留在服务端算
  （`JE-MANUAL-` 且未红冲），前端不重复判前缀；界面上用 `el-table` 行展开而不是抽屉，展开才请求、按凭证号
  串缓存，人工凭证可就地红冲。端点与 `ledger-integrity` 同档只给平台管理员，只读不写审计。
  已知限制：`entryNos` 不截断；每次展开发一次请求不缓存（凭证不可变追加，缓存收益低、失效成本高）；
  不做跨单追溯。其余五支孤儿的归集粒度仍是一张凭证一行，只有人工补账支可能多张
- M84-1 账本巡检识别重复入账（ADR 0130）：同一单上自动凭证（`JE-PAY-` / `JE-REFUND-`）与人工补账凭证
  （`JE-MANUAL-`）**各记了一次全额**时，净借方是应记金额的 2 倍，原来落成 `AMOUNT_MISMATCH`——页面文案
  「借方 398.00 / 应记 199.00」读起来是「记多了，去改数」，而这正是 ADR 0063 立枚举顺序时要避免的误导：
  正确动作是红冲多余的那张，不是改数。新增 `DUPLICATE_ENTRY`（第七值，追加末尾，不改动前六项在 `byIssue`
  里的顺序），判据收紧到「自动链与人工补账链各自恰好等于单据金额」——任一侧不等额说明是补多/补少，
  仍归 `AMOUNT_MISMATCH`，报出来的每一条都能直接照做。判定顺序插在「已红冲」之后、「金额不符」之前：
  双记的净额是 2 倍，先比金额就永远落不到重复上。多出来的固定是人工那张：自动凭证记的是渠道回调的事实，
  人工补账是在「这笔钱没有自动记账」的错误前提下补的，前提被推翻后它就是多余的，不让运营在两张里挑。
  finding 加可空 `redundantEntryNo`（由 `MIN(je.entry_no) FILTER (...)` 取出，规则已保证这时只有一张），
  界面上据它出「红冲 JE-MANUAL-…」按钮，复用既有 `POST /api/console/ledger/entries/{entryNo}/reverse`，
  不新增动作接口；`detail` 不塞凭证号——那是给人读的散文，让前端解析字符串取号格式一改就断。
  **不自动修正历史双记**（ADR 0126 的结论仍然成立）：自动红冲要求程序判断哪张多余，程序能判断的只有
  这条窄规则，真要做也该由人在页面上点一次确认。已知限制：三条以上凭证仍归 `AMOUNT_MISMATCH`
- M83-5 孤儿扫描覆盖人工补账与业务红冲（ADR 0129）：`ORPHAN_ENTRY` 是唯一一支反向扫描——从
  `journal_entry` 出发、剥单号、`LEFT JOIN` 业务表，单据不存在即「钱记了，单没了」。它此前只认
  支付、退款、结算出账、结算冲红四个前缀，M81/M82 引入的 `JE-MANUAL-` 与 `JE-REVERSAL-` 完全在
  视野外：补账入口校验的是 `manual_review` 台账而不是业务表，台账被清、单号被手工改、或有人直接写库
  塞一张 `JE-MANUAL-PO-不存在`，账上多出一笔钱却没有任何差异类型覆盖它；红冲同理，原凭证没了就成了
  「凭空冲掉一笔」。现在补两支：人工补账支的单号取 `subject_no`，**不能**再用 `substring` 剥凭证号——
  ADR 0128 的 `#n` 后缀会剥出 `PO-1#2` 这个假单号、join 必然落空、全部误报；并按 `subject_no` 归集，
  同一单的多张补账凭证只报一行、借方合计求和（按凭证号分组会把同一笔钱刷成三行，处置动作却只有一个）。
  红冲支只判「原凭证在不在」，`order_id` 给被冲的凭证号：不继承原凭证的孤儿判定——原凭证若是孤儿，
  前几支已经报过，再报一次是同一件事两行。`orderType` 加 `MANUAL` / `REVERSAL` 两个值让界面区分
  「谁记的这笔钱」，不新增 `LedgerIntegrityIssue` 枚举值（处置动作完全一样，只是让 `byIssue` 与指标
  tag 翻倍）。`checkedEntries` 随两支一起变大：它是孤儿扫描看过的凭证条数，漏计会让页面少报覆盖面。
  已知限制：一单多张补账凭证只报一行，看不到「具体哪几张凭证」，要下钻得走凭证详情。
  测试 `LedgerOrphanManualEntryIntegrationTest` 4 例（补账指向不存在的单、同一单两张合并、
  指向真实支付单不报、无源红冲）；前端标签断言 1 例。
- M83-4 凭证按业务单号归集，红冲之后可重新补账（ADR 0128）：M81 的补账凭证号固定
  `JE-MANUAL-<单号>`，红冲不改「账上有没有凭证」，于是红冲后想重补一律 409——运营只能改库。
  根因不只是那一个判断，而是**凭证的身份靠凭证号字符串推导**：`hasAnyEntry` 用
  `entry_no IN (三个精确值)`、台账 `LEFT JOIN journal_entry jm ON jm.entry_no = 前缀 || 单号`、
  巡检 `je.entry_no IN (四条精确值)`、商户净额 `substring(entry_no FROM offset)` 反解单号再 join 回业务表。
  同一单一旦能有第二张人工凭证，这四处全部失效，而 `substring` 反解会得到 `PO-X#2` 这种拼不回去的
  假单号，商户净额静默少算。现在：`journal_entry` 加 `subject_no VARCHAR(64)`（V36 回填支付/退款/人工
  及其红冲四类凭证 + 部分索引），凭证号只保留人读前缀；人工凭证序号化
  `JE-MANUAL-<单号>[#2|#3…]`（`#` 作分隔符——业务单号本身含 `-`，用 `-` 会让 `JE-MANUAL-PO-1-2`
  与 `JE-MANUAL-PO-1` 的族边界有歧义；第一张不带序号，保持存量形态），序号在业务单行锁内推
  max+1，`post` 之后回查凭证是否存在（`ON CONFLICT DO NOTHING` 撞号会静默成功，那是最坏结果）。
  补账前置拆成两问：自动链（`JE-PAY-`/`JE-REFUND-`）精确有凭证 → 409；人工链还有**未被红冲**的一张
  → 409；全部被红冲 → 放行并写 `#n`。「存在未被红冲的凭证」与「家族净额非零」在本族里等价，
  判存在便宜。台账的 `has_ledger_entry` 与 `settled_unbooked` 随之改口径——红冲之后缺口**重新出现**，
  与原凭证仍在不算钱的账本事实一致；人工链取最新一张（`LATERAL` + 长度倒序，避免一单多凭证把台账行放大，
  也避免 `#10` 排在 `#9` 前）。巡检与商户净额改按 `subject_no` 取家族，人工链用 `#` 作边界匹配序号族，
  `PO-1` 不会误命中 `PO-10`。ADR 0124 第 3 条（红冲不改变缺口口径）被显式推翻：「重补撞主键被静默吞掉」
  这条致命理由在序号化 + 回查之后不再成立。已知限制：`subject_no` 只覆盖业务凭证，结算凭证留空；
  重新补账不校验红冲原因与再补原因是否矛盾。测试 `ManualEntryReentryIntegrationTest` 4 例（补→冲→再补
  净额回到单据金额且三张凭证、再补后回调仍避让、红冲后回调不再避让、有生效凭证时再补 409），
  `LedgerReversalIntegrationTest` 的缺口断言按新口径更新。

- M83-3 补账与回调按业务单行串行化（ADR 0127）：M83-2 的避让是「先查再写」，两侧都没对业务单行加锁，
  补账与回调同时命中同一单时，两个事务都可能读到「对方还没写」，双记的窗口仍在。已有设施都挡不住：
  乐观锁只保护状态推进，凭证表不能加「同单最多一张」唯一约束（红冲与重新补账都要再写一张），
  幂等键只作用在创建扣款那一层。现在两侧都先把业务单行锁住，把「读已有凭证 → 写新凭证」收进同一把锁：
  `PaymentOrderRepository` / `RefundOrderRepository` 各加 `findByIdForUpdate`（`SELECT … FOR UPDATE`，
  只读方法原样保留），回调侧 `applyNotification` 读支付单、`doCompleteRefund` 读退款单改走加锁读
  ——两处本就在 `TransactionTemplate` 内，加锁不引入新事务；补账侧 `ManualLedgerEntryService.post`
  加 `@Transactional`，**先锁业务单行再判** `hasAnyEntry`，顺序不能反（反了就是锁住之后才去查一张
  会被别人抢先写进来的表）。锁顺序固定「业务单行 → 凭证表」，四条路径（补账、支付回调、退款完成、
  支付回调里的账单回写）无环，不会互相等死。结果由锁决定而非时序：后到的一方读到的一定是已提交的
  凭证，于是要么 409 不补账、要么跳过自动记账，账上始终只有一张。回调事务内没有外部 HTTP，等锁是
  毫秒级，不做锁等待超时。已知限制：红冲与回调的并发未加锁（红冲锁的是凭证行），留作后续。
  测试 `ManualEntryLockIntegrationTest` 2 例，用两个线程 + 两个 `CountDownLatch` 造真实阻塞，
  并先断言「窗口内拿不到结果」（`get(350ms)` 超时）确认真被锁住，再看提交后的收敛结果。

- M83-2 自动记账避让已生效的补账凭证（ADR 0126）：M81 只拦了「先回调、后补账」一个方向，
  反方向（先补账、渠道后回调成功）在 `applyNotification` / `doCompleteRefund` 的成功分支没有守卫——
  两条分支都是无条件记账，于是同一笔钱以 `JE-MANUAL-` 与 `JE-PAY-` 各记一次，`1101` / `2201` 上
  变成单据金额的两倍，商户待结算净额一起翻倍，会真的多付钱。现在记账前先问一次「账上这块钱还在不在」：
  `LedgerPort` 增加只读 `exists(entryNo)`，`JE-MANUAL-<单号>` 存在**且未被红冲**时才跳过自动记账，
  并计 `yichen_ledger_posting_skipped_total{reason="manual_entry"}`、写一条带单号与凭证号的 WARN。
  被跳过的只有记账一行：状态推进、Outbox、账单回写、订阅恢复照常——渠道回调送达的是资金事实，
  与「这张凭证写过没有」是两件事，因为账已记过就让单卡在 `PAYING` 比原问题更难收拾。已红冲的单
  不避让（人工那张净额已被冲成 0，自动凭证正好把账补回来），判的是净额而不是凭证存在，与巡检
  （ADR 0125）同一口径，避免把「双记」修成「漏记」。已知限制：避让是「先查再写」，两侧都没对
  支付单行加锁，补账与回调同时命中同一单的极小窗口内仍可能双记（该窗口已由 M83-3 的
  `findByIdForUpdate` 串行化收口）；
  红冲后重新补账（凭证号被占）仍留作后续。
- M83-1 账本视图承认人工凭证与红冲（ADR 0125）：M81 的补账凭证 `JE-MANUAL-` 与 M82 的红冲凭证
  `JE-REVERSAL-` 都不在账本巡检的前缀候选里，于是「台账说已入账、巡检说凭证缺失」「账本欠商户一笔、
  商户净额说没有」两处矛盾同时存在。巡检的支付链与退款链改成按**净借方**判定：凭证候选是
  `JE-PAY-` / `JE-REFUND-` / `JE-MANUAL-` 以及各自 `JE-REVERSAL-` 的集合，净借方 = 本位凭证借方合计 −
  红冲凭证借方合计；判定顺序为缺失 → 借贷不平 → **已红冲** → 金额不符，新增差异类型 `REVERSED_ENTRY`
  （有红冲且净额为 0），`actualAmountMinor` 给净额 0。红冲后借贷仍相等，若不先判红冲会落成
  `AMOUNT_MISMATCH`，把处置从「重新补账」误导成「改数」。`REVERSED_ENTRY` 追加在枚举末尾，
  `byIssue` 前五项位置不变（六类固定全量返回）；指标 `findings.detected{issue=REVERSED_ENTRY}` 自动出现。
  商户待结算净额同口径：`2201` 分录增加人工补账与人工红冲两类，归属靠 join 业务表命中判断，
  红冲靠借贷方向自然相抵。已知限制：孤儿扫描仍不看人工与红冲凭证；「先补账、后渠道回调」仍会写出
  第二张 `JE-PAY-` 造成双记，回调避让与红冲后重新补账留到 M83-2（ADR 0125）。
- M82 补账凭证的红冲（ADR 0124）：M81 的已知限制是「补错了不能撤」——撤销结案语义反了（运营明明
  处理过），删库又绕过校验与审计、让 `1101`/`2201` 余额凭空变化。新增
  `POST /api/console/ledger/entries/{entryNo}/reverse`，按会计标准做法追加一张
  `JE-REVERSAL-<原凭证号>`：分录条数、科目、金额全部照抄后 `DEBIT ↔ CREDIT` 互换，原凭证**不删不改**，
  两张一正一负、净值归零、审计链完整。只有 `JE-MANUAL-` 前缀可冲——自动凭证记的是**渠道事实**，
  人红冲它等于把「钱到底动了没有」从账上抹掉，自动凭证错了走业务路径；一张只能冲一次（凭证号由
  原凭证号确定，第二次写会被主键静默吞掉，所以先查后写直接 409）。**红冲不改变缺口口径**：
  `hasLedgerEntry` 仍为 true、`settledUnbooked` 不变——补账凭证号幂等，把红清算回「未入账」会让
  重补被 `ON CONFLICT DO NOTHING` 静默吞掉，界面提示成功而账上什么都没写（ADR 0124 第 3 条）。
  台账新增 `ledgerEntryNo` / `entryReversed`，界面把「有落点」与「已红冲」分开显示，只有
  「人工补账 + 未冲过」且是管理员才给「红冲」按钮，原因必填 1–200 字（超长 400 不截断）。
  仅平台管理员，审计 `MANUAL_ENTRY_REVERSE`。Flyway `V35` 把 `journal_entry.entry_no` /
  `journal_line.entry_no` 放宽到 `VARCHAR(128)`（红冲多套一层前缀会越过原来的 64）。

- M81 线下已结的补账凭证（ADR 0123）：M80 让「线下已了结但账上没有这笔」看得见，但只是看得见——
  撤销结案语义反了（运营明明处理过），补账原来只能直接写库跳过所有校验与审计。新增
  `POST /api/console/manual-reviews/{id}/ledger-entry`，约束刻意收紧：只接受 `MANUAL_SETTLED`；
  **金额、科目、方向全部照抄单据、请求体无参数**（支付借 `1101` / 贷 `2201`，退款方向相反，
  规则放进 `PaymentPosting.manualSettledPayment` / `manualSettledRefund`，借贷平衡由
  `LedgerPort.JournalEntry` 构造器兜底）；凭证号 `JE-MANUAL-<单号>` 与 `JE-PAY-` / `JE-REFUND-`
  分开前缀，事后能分出人补的和自动写的；该单在任何前缀下已有凭证即 409（渠道后来回调成功已写
  `JE-PAY-`，再补就是重复记账）；仅平台管理员（补账动账本，比结案严一档），审计 `MANUAL_ENTRY_POST`。
  M80 的缺口判定扩成三个前缀的 `COALESCE`，补账后 `hasLedgerEntry` 转 true、`settledUnbooked` 减一，
  「未入账」标记自然消失。台账操作列对「已结 + 未撤销 + 无凭证」的行给「补账」按钮，确认框写明
  凭证号与两个科目。**没有红冲**：补错不能撤销这张凭证（已知限制）。

- M80 线下已了结的账本留痕核对（ADR 0122）：M49 账本巡检只扫成功单（支付 `SUCCEEDED` /
  `PARTIALLY_REFUNDED` / `REFUNDED`、退款 `SUCCEEDED`），而 M77 结案的单都停在 `PAYING` / `PROCESSING`，
  巡检看不见；M79 之后这批单又退出全部自动重放，于是「运营说 `MANUAL_SETTLED`（资金已在系统外处理完）、
  账上却查不到 `JE-PAY-<单号>` / `JE-REFUND-<单号>`」可以完全静默。现在台账每行多 `hasLedgerEntry`
  （两个 `LEFT JOIN journal_entry` 按 `mr.target_type` 挂上，凭证号前缀引用 `PaymentPosting` 常量、
  与 M49 巡检同源），列表多 `unbooked=true` 过滤，汇总多一格 `settledUnbooked`。**只核 `MANUAL_SETTLED`**：
  四个结论里只有它声称资金动过；`CHANNEL_ABSENT` 天然无凭证（算进来就是天天报警），
  `CHANNEL_CONFIRMED` / `OTHER` 不是终局。接口只回答「有没有」，不生成调整凭证——补账是人的决定。
  控制台台账页汇总多一格红色「已了结但账上无凭证」（可点击切换过滤），行内 `MANUAL_SETTLED` 无凭证时
  加「未入账」徽标。

- M79 终局结案退出自动重放（ADR 0121）：M77/M78 让「人怎么想」记全了，但后台不知道人做过判断——
  四条自动重放/回查的候选 SQL 只认单据状态，标完 `CHANNEL_ABSENT` / `MANUAL_SETTLED` 后 Job 仍会把同一张单
  拾起来：轻则白折腾渠道，重则 `MANUAL_SETTLED` 被用原单号再发一次扣款/退款（幂等键 24 小时窗口外
  就是一次真实资金动作）。现在四条候选（`findStaleProcessing`、`findUnknownCharges`、
  `findParkedUnknownCharges`、`findRecoverablePayments`）各加
  `NOT EXISTS (... revoked_at IS NULL AND conclusion IN (:terminal))`，终局结论集合收敛到
  `ManualReviewConclusions.TERMINAL` 一处，SQL 用参数传而非字面量。**按结论分级**：`CHANNEL_CONFIRMED`
  与 `OTHER` 保留重放（幂等、能让本地收敛）；**撤销即恢复**，不需要补偿任务。表结构零改动（不落
  `stop_retry` 列，避免两处口径）；积压计数刻意不加过滤。台账 `ManualReviewLogRow` 新增 `stopsRetry`，
  前端结论列给「已停自动重放 / 参与自动重放」徽标，结案对话框逐个结论写明后果
- M78 人工结案台账（ADR 0120）：M77 写的结案记录只有三处列表行内可见，回答不了「上周谁把哪些单结掉了、
  结论分布如何」「结完之后单据到底收敛了没有」「撤销过的还能不能查到」。新增 `GET /api/console/manual-reviews`
  按**结案记录**分页（`targetType` / `conclusion` / `status` / `from`–`to` / `merchantId` 过滤），一行把结案本体、
  撤销三列与单据现状（`orderStatus` / `stillStuck` / 金额 / 商户）并排给出；`stillStuck` 服务端算
  （支付 `PAYING`、退款 `PROCESSING`）。新增 `GET .../summary` 四数汇总：`active` / `revoked` /
  `activeStuck`（生效但单据仍悬置）/ `activeSettled`（生效且已收敛）——后两个数才是「结案有没有用」。
  `status` 专指结案是否生效（`ACTIVE` / `REVOKED`），不是单据状态；其他值按不筛处理。商户归属沿单据
  （`payment_order` / `refund_order → payment_order`），不往 `manual_review` 冗余 `merchant_id`。表结构零改动
  （V34 已有索引够用），只读不写审计；前端新增 `/manual-reviews` 页（汇总四格 + 台账表 + 行内撤销 +
  单号跳详情）
- M77 悬置单的人工结案标记（ADR 0119）：M71–M76 让三类悬置「看得见、点得动、能回看」，但 `stillStuck` 长期
  等于 `orders` 时运营没有出口。新增 `manual_review` 表（V34）与三个端点：
  `POST /api/console/payments/{id}/manual-review`、`POST /api/console/refunds/{id}/manual-review`、
  `POST /api/console/manual-reviews/{id}/revoke`。**结案不改单据状态**（支付单仍 `PAYING`、退款单仍
  `PROCESSING`）：直接改状态属于「解决」，会释放账单在途名额（ADR 0035）或退款额度（ADR 0117），
  把账实差异藏起来。前置条件为单据仍在未完成状态，否则 409；重复结案 409（唯一索引兜底）；撤销只写
  `revoked_at` 三列不物理删。结论四值 `CHANNEL_CONFIRMED` / `CHANNEL_ABSENT` / `MANUAL_SETTLED` / `OTHER`，
  备注 0–512 字；商户自助（不动钱），越权与不存在统一 404，审计 `MANUAL_REVIEW_MARK` / `MANUAL_REVIEW_REVOKE`
- M77 客观量与动作量分层：原三个悬置 Gauge（`yichen_payments_recover_parked`、
  `yichen_billing_charge_unknown_parked`、`yichen_refund_processing_oldest_seconds`）语义不变、结案后不降，
  另增 `…unreviewed` 系列，`deploy/observability/alerts.yml` 的三条悬置告警切到 unreviewed；悬置摘要多
  `unreviewed`，总览 `parked` 每类多 `reviewed*`，前端做减法显示「还要人管几张」
- M76 人工介入的效果回看（ADR 0118）：运营总览的 `GET /api/console/overview` 多一个 `manualActions`，
  由审计表统计三类手动动作（`PAYMENT_RECOVER` / `CHARGE_RECOVER` / `REFUND_REPLAY`），每类给
  `attempts`（审计条数）、`orders`（按单号去重的张数）、`stillStuck`（其中当前仍在悬置的张数）。
  窗口 `yichen.console.overview.manual-action-window-hours`（默认 24，`<= 0` 时全 0）。
  「仍未收敛」按当前状态判定（`PAYING` / `PROCESSING`），不叠时间阈值；商户切片沿单据归属而非
  `audit_log.merchant_id`，平台代操作也算在商户头上。前端并进「悬置未收口」卡片底部一行，不加新区块。
  无迁移、无新表、无新指标、无新端点
- M75 退款卡单的手动重放（ADR 0117）：退款单页给 `PROCESSING` 的行加「立即重放」，
  `POST /api/console/refunds/{refundId}/replay`，与 `RefundRecoveryScheduler` 走同一条执行路径
  （按原退款单号构造 `RefundRequest` → 渠道 → `completeRefund`），只是不等 60 秒超时。渠道按退款单号幂等，
  重放**不会**退两次钱，只可能把「渠道已退、本地未记」的单补上，因此对商户开放（越权与不存在统一 404）；
  重复点击由 `doCompleteRefund` 的终态守卫收敛，第二次直接 `SKIPPED`、不多记账不多出凭证。返回四态
  `outcome`：`SUCCEEDED` / `FAILED`（渠道明确拒绝） / `STILL_PROCESSING`（渠道仍无定论，单留在处理中） /
  `SKIPPED`，前端分别提示；写审计 `REFUND_REPLAY`，指标 `yichen.refund.manual_replay{outcome}`
- M74 扣款未知单的手动回查（ADR 0116）：扣款尝试页给 `PAYING` 的行加「立即回查」，
  `POST /api/console/billing/charge-attempts/{paymentOrderId}/recover` 复用
  `PaymentApplicationService.recoverUnknownCharge`——按原单号只读查渠道，查到成功才补账本与出账事件，
  绝不重新发起扣款。之前运营面对未知扣款单只有「重扣」，而重扣在结果未知时被禁止，等于没有安全动作。
  存在性校验与列表共用扣款尝试投影（`JOIN invoice`），普通支付单与越权统一 404；对商户开放（不动钱），
  写审计 `CHARGE_RECOVER`（与 `PAYMENT_RECOVER` 分开，两个页面各自可追溯）。返回 `outcome` +
  回查后状态，前端按 `SUCCEEDED` / `FAILED` / `STILL_UNKNOWN` / `SKIPPED` / `UNRESOLVABLE` 分别提示
- M71-1 普通支付单悬置的渠道回查（ADR 0112）：`PaymentRecoverJob` 扫 `invoice_id IS NULL` 且
  `status='PAYING'` 且 `provider` 非空的单，安静 24 小时后按订单号只读回查渠道（`queryCharge`），
  成功走 `applyNotification` 补账本与 Outbox、失败走 `markFailed` 关单；超 7 天窗口只计入
  Gauge `yichen.payments.recover.parked` 交人工核对。**只回查不重放**——普通支付的渠道创建没带
  幂等键，重放等于二次下单。独立开关 `yichen.payment.recover.enabled`（默认关闭）与独立 cron，
  不挂在订阅计费调度上；与扣款收口按 `invoice_id` 严格互斥
- M71-2 悬置支付单的控制台可见面与手动回查（ADR 0113）：支付单页加「仅看悬置」开关，复用支付列表
  （`stalled=true`），筛选条件与自动任务候选查询逐字一致；顶部摘要分 `withinWindow`（等自动）与
  `parked`（须人工）两个数，阈值随响应回带。行内「立即回查」调任务同一条只读用例，查到成功才补账本与事件，
  渠道仍无定论时如实返回 `STILL_UNKNOWN` 且单据保持支付中；对商户开放（不动钱），越权 404，写审计
  `PAYMENT_RECOVER`。刻意不做批量回查，也不提供「强制关单」

- M72 悬置量的告警闭环（ADR 0114）：`YichenPaymentRecoverParked` 与 `YichenChargeUnknownParked` 两条规则，
  阈值 `> 0`、`for: 30m`、severity `warning`；两条都带 `enabled` 前置，为此新增
  `yichen_payments_recover_enabled` 与 `yichen_billing_charge_unknown_enabled` 两个指标——关掉开关只停调度，
  `parked` 会停在上一轮的值，不带这个条件就是永不熄灭的假告警。开关关闭期间悬置量不可观测属已知限制
- M73 悬置并进运营总览（ADR 0115）：`GET /api/console/overview` 加第七区块 `parked`，分列普通支付悬置、
  扣款未知悬置、退款卡单三个数。只数自动机制已经交不动的那部分——支付与扣款取「超过回查/重放窗口」，
  退款取「发起超过 `yichen.refund.processing-timeout-seconds`」；窗口内的一律不计，避免运营和任务抢同一张单。
  三个数不合并，因为处置动作不同。控制台总览加一张「悬置未收口」卡片，三项明细各自下钻；
  `RefundListView` 支持 `?status=` 初值。判定 SQL 与各自的自动任务保持一致，无迁移、无新表、无新指标

### 修复

- 支付单列表的计数语句缺表别名：`listPayments` 的 total 用 `SELECT COUNT(*) FROM payment_order`
  直接拼 `where`，而 M77 给谓词加了 `po.` 前缀（`REVIEW_COLUMNS` 的 join 需要别名），带 `stalledBefore`
  或日期区间时整页 500（`missing FROM-clause entry for table "po"`）。计数语句同步改成
  `FROM payment_order po`
- 月度对账单打包下载的审计 `target_type` 超长：该列是 `VARCHAR(32)`，原值
  `SETTLEMENT_MONTH_STATEMENT_EXPORT`（33 字）写不进去，`ConsoleAuditRecorder` 只 WARN 不抛，
  下载成功但审计静默丢失。`target_type` 改成 `MONTH_STATEMENT`，动作全名仍留在 `action` 列
- 镜像构建的依赖下载韧性（ADR 0109）：`Dockerfile` 去掉 `/root/.npm` 缓存挂载——它寄生在 CI 的 gha
  构建缓存里，tarball 条目一旦损坏，`npm ci` 会在几十秒内稳定失败，只能靠空提交重跑；npm 放宽到
  `fetch-retries=5` 与 2 分钟退避上限并关掉 audit/fund，Maven 显式 `retryHandler.count=3`
- 内嵌 Tomcat 覆盖到 `11.0.30`，修掉 `tomcat-embed-core` 的 `CVE-2026-118028`（CRITICAL，Trivy 阻断镜像发布）。
  Spring Boot 的 BOM 是 `import` 引入的，其内部 `${tomcat.version}` 无法被子项目覆盖，必须在
  `dependencyManagement` 里显式声明 `tomcat-embed-core` / `-el` / `-websocket`

### 变更

- M70-2 多版本月度对账单的版本标识（ADR 0111）：月报历史表在「对账单号」后多一列「版本」，同商户
  + 同月 + 同币种出现两份以上时，最新一份标 `vN 最新`、其余标 `vN 旧版`，只有一份的组显示 `-`。
  版本是派生值不落库：按 `(generated_at, id)` 升序编号，列表与详情都返回 `versionNo` / `versionCount`
- M70-1 体检到补发的动作闭环（ADR 0110）：月报抽屉的「漂移体检」对话框里，`DRIFT` 行多一个「补发」按钮，
  按当期口径追加一份新的月度对账单（商户号、月份、币种取自该行），旧单不改不删，二次确认里写明
  「发给商户只发新的那份」。走的是同一个单户生成端点，所以内容没变时它返回的仍是原来那份——界面只会提示
  「先重新体检」，不会谎报补发成功；`已消失` 的行没有这个按钮（当期已无资金流，重新生成必然被拒）。
  补发后体检与单据列表各重拉一次
- M68-2 整月漂移体检的控制台呈现（ADR 0108）：月报抽屉按钮条加「漂移体检」（与「出单覆盖」并列、仅管理员），
  沿用月报的月份与币种。对话框顶部四块计数 `扫描单据`/`一致`/`漂移`/`已消失`，正文只列异常行（`已消失` 在前、
  摘要报前三个字段名 + 总数）；行内「自检」先关体检再开自检，不叠两层遮罩；`truncated` 显式提示「还有没扫到的」。
  后端与契约零改动；前端 216 → 221
- M68-1 整月漂移体检（ADR 0107）：新增
  `GET /api/console/settlements/monthly/statements/drift-scan?month=&currency=[&merchantId=]&limit=`，一次扫完该月
  该币种**已出的**月度对账单，返回 `scanned`/`matched`/`drifted`/`gone` 四计数与只含异常的行（`GONE` 在
  `DRIFT` 前）。比对逻辑与单份自检同源（抽出私有 `compare`），同一商户多版本单按「商户 + 区间」共享一次重算；
  仅平台管理员、限 `200` 份且达上限标 `truncated`、只读不写审计不改快照。契约 paths 106 → 107；测试
  `SettlementMonthStatementDriftScanIntegrationTest` 5 例
- M67-2 漂移自检的控制台呈现（ADR 0106）：月报抽屉里每份月度对账单的操作列加「自检」，打开「口径自检」
  对话框——一次一份、打开即查、关闭即清。`MATCH` 只给「与当期月报一致」成功条**不渲染差异表**；
  `DRIFT` 给「项目/单据/当期」三列差异表，只列不一致项、金额按币种格式化、不画方向箭头；
  `GONE` 给红色警示并说明单据仍然有效。不放写按钮，补发走月报里的重新生成。后端与契约零改动（复用 ADR 0105
  的端点）；测试 `SettlementListView.spec.ts` 3 例
- M67-1 月度对账单与当期口径的漂移自检（ADR 0105）：新增
  `GET /api/console/month-statements/{statementId}/drift`，按快照里的 `monthStart`/`monthEndExclusive` 与当前
  时区重算当期同口径现值，与快照比 `settledCount`/`settledMinor`/`reversedCount`/`reversedMinor`/`netMinor`/
  `eventCount` 六项，只返回不一致项。三态：`MATCH`（全等、差异清单为空）、`DRIFT`（仍有该币种事件但数字变了）、
  `GONE`（当期已无事件，`current` 为 `null`）。**只读**——不回写快照、不写审计、不修正单据；权限与单份详情
  一致，商户越权与不存在统一 404。契约 paths 105 → 106（新增 3 个 schema），安全配置零改动；测试
  `SettlementMonthStatementDriftIntegrationTest` 4 例
- M66-2 覆盖表到动作的闭环（ADR 0104）：控制台「出单覆盖」对话框内可动手——`MISSING` 行
  「补出单」直接调批量端点、`merchantIds` 只带这一户，按四态结论报数（**跳过是口径不一致的告警，不是成功**），
  动作后覆盖表与单据列表一起重拉；有单的行「看版本」就地展开该户该月该币种的全部单据（再点收起），
  不跳页、不动月报筛选器。一行只放一个补出单在飞，其余行禁用。后端与契约零改动；
  测试 `SettlementListView.spec.ts` 3 例
- M66-1 月度对账单出单覆盖概览（ADR 0103）：新增
  `GET /api/console/settlements/monthly/statements/coverage?month=&currency=[&merchantId=]&limit=200`，
  把「这个月该出的单」（月报同一段归月 SQL 枚举的商户）与「已经出了的单」（月度对账单列表）对齐成一张表，
  只做对齐不判金额。一行一商户四态：`MISSING`（有资金没单）/ `MULTI_VERSION`（多份，冲红补发）/
  `EXTRA`（没资金流却有单）/ `COVERED`（正好一份），排序缺失 → 多版本 → 额外 → 已覆盖，同类按商户号。
  **空集返回 200 与全 0 计数**（空表本身就是答案，与打包的空集 404 刻意不同）、上限 200 户超出标
  `truncated` 而不 400；只给平台管理员（与批量出单同一道门）；不落快照、只读、不写审计。
  控制台月报抽屉新增「出单覆盖」按钮与对话框（六块计数 + 明细，异常优先）。契约路径 104 → 105；
  测试 `SettlementMonthStatementCoverageIntegrationTest` 5 例 + `SettlementListView.spec.ts` 2 例
- M65-2 月度对账单批量打包下载（ADR 0102）：新增
  `GET /api/console/settlements/monthly/statements/export.zip?month=&currency=[&merchantId=]`，响应一个 zip：
  `index.csv`（单据号,商户号,月份,币种,净额(分),事件数,生成时间,文件名，带 BOM）打头，后跟每单
  `<单据号>_<商户号>.csv`，单份 CSV 与「下载 CSV」同一段序列化、逐字节一致。**每个商户只打最新一份**——
  同月冲红补发会产生多份历史，包里出现同期的两个数字就是事故；币种必填不混币（索引金额无币种前缀）；
  空集 404、去重后达到 200 份 400；商户用户按登录态切片（传别人的商户号无效）。只读但记一条审计
  `SETTLEMENT_MONTH_STATEMENT_EXPORT`（targetId `月份/币种`，detail 写份数与范围）；同步组装字节数组，
  不落临时文件、不加批次表。控制台月报抽屉「月度对账单」小节新增「打包下载」按钮
- M65-1 月度对账单批量出单（ADR 0101）：新增 `POST /api/console/settlements/monthly/statements/batch`，
  一次给「这个月该发的」全部商户出单。不传 `merchantIds` 即按月报同一段归月 SQL 枚举当月该币种有资金流的
  全部商户，显式传入则只处理这些且要求每个商户都存在（有一户不存在整体 404）。**只编排不重算**：把单份
  生成抽成独立 bean（每户一个事务）后逐户调用，指纹幂等语义不变，连跑两次全部 `REUSED`。逐户四态
  `CREATED`/`REUSED`/`SKIPPED`/`FAILED`，整批不因某一家失败而失败；只给平台管理员（批量一定跨商户），
  上限 500 户，不引入批次表，审计 `SETTLEMENT_MONTH_STATEMENT_BATCH`。控制台月报抽屉的「月度对账单」小节
  新增「批量出单」对话框：留空即全量、可按逗号或换行填商户号，结果逐户列出跳过/失败原因
- M64-2 月度对账单（ADR 0100）：月报是查询，批次事后冲红会让历史月份的数字变化，而商户月底发给财务的单据
  不能变。新增 `POST`/`GET /api/console/settlements/monthly/statements`、
  `GET /api/console/month-statements/{id}` 与 `/export.csv`，把某月某币种的口径冻结成一张只增不改的快照
  （一张单据 = 商户 + 币种 + 月份）。**口径不复制**：月报的归月 SQL 抽成共享的 `SettlementMonthlyQuery`，
  月报与对账单走同一段 SQL。幂等靠事件指纹（事件数、出账合计、冲红合计），内容没变时返回既有那份、
  数字变了才补发；该月该币种没有净额大于 0 的批次时 409，不出全零空单；`month` 必填不猜当前月；
  明细一行一条事件、CSV 带 BOM；登录即用并按租户切片，商户用户归属取登录态，管理员必须显式传商户，
  生成写审计 `SETTLEMENT_MONTH_STATEMENT`。控制台结算页的月报抽屉底部新增「月度对账单」小节
  （币种选择、生成、历史列表、下载 CSV）。不做结账锁月
- M64-1 结算月报（ADR 0099）：新增 `GET /api/console/settlements/monthly?month=YYYY-MM` 与
  `GET /api/console/settlements/monthly/export.csv`，把跨批次的资金流按月汇总，回答商户月底那句
  「这个月总共结了多少、含哪几批、有没有退回来的」。**查询不是凭证**：月报随批次状态变化，要发给商户的
  定稿仍走对账单快照。归月按资金发生时间——出账计 `settled_at`、冲红计 `reversed_at`，
  跨月冲红让同一批次在两个月各出现一次（方向相反）；只统计净额大于 0 的批次（零额不产生凭证），
  币种各自汇总不折算；月份边界取 `yichen.reconciliation.zone`（默认 `Asia/Shanghai`）。
  返回按币种的分桶合计与逐条事件（方向、批次、商户、期间、金额、批次状态），CSV 一行一条事件、
  带 UTF-8 BOM。登录即用并按租户切片，商户用户只看自己，管理员可传 `merchantId` 收窄（不存在 404），
  只读不写审计。控制台结算页新增「月报」抽屉（月份选择、币种卡片、事件表、下载 CSV）
- M63-3 结算差异的事后复核（ADR 0098）：账本一致性巡检（`GET /api/console/billing/ledger-integrity`）新增
  差异类型 `SETTLED_WITH_DIFFS`——结算批次已经出账，但它覆盖的业务日区间里还有未闭合的 `OPEN` 对账差异。
  出账闸门只管按下按钮那一刻，事后补跑对账、流水晚到、闸门降级放行的情况此前无人提示，而钱已经到了商户手里。
  判定口径与闸门完全一致（同商户、同币种或明细未记币种、`biz_date ∈ [periodStart, periodEnd)`、只数 `OPEN`），
  差异条数按需现算不落库，工单关掉后下一轮自动消失；只报 `SETTLED`（`REVERSED` 已冲回、`DRAFT`/`CONFIRMED`
  闸门不拦）。`LedgerIntegrityFinding` 新增可选 `detail`，本类写「N 条未闭合差异（类型列表）」，
  金额两列仍是正常的应记/实记值；`byIssue` 固定五类全量返回，新类型排在最后
- M63-2 出账前对账差异闸门（ADR 0097）：`POST /api/console/settlements/{batchId}/settle` 在动钱前先看
  同商户、同币种、同业务日区间内还有多少张 `OPEN` 差异工单，有则 `409` 并在报文里给出条数与差异类型。
  只拦出账（生成与确认不动钱），`RESOLVED` 不拦，币种缺失的对账明细也算进来。开关
  `yichen.settlement.require-clean-reconciliation` 默认 `true`，配成 `false` 只记 WARN 日志并放行
  （渠道长期挂账这类差异关不掉，硬拦会把人逼去改库）。批次详情新增 `blockers`
  （`openDiffTickets` / `diffTypes` / `enforced`），控制台抽屉据此直接给出红字提示
- M63-1 结算对账单（ADR 0096）：新增 `POST /api/console/settlements/{batchId}/statements`、
  `GET /api/console/settlements/{batchId}/statements`、`GET /api/console/statements/{statementId}`、
  `GET /api/console/statements/{statementId}/export.csv`。对账单是**快照**而非视图：生成时把批次头（金额、
  生成时刻的状态、结算/冲红凭证号）与逐笔明细整份复制进 `settlement_statement` / `settlement_statement_item`，
  之后批次被冲红、同区间重新生成都不会改动它——发给商户的那份数必须始终对应当时的样子。只允许
  `CONFIRMED` / `SETTLED` / `REVERSED`（`DRAFT` 金额还会变、`VOID` 已作废，均 409），一个批次可补发多份。
  CSV 一行一条明细、元信息逐行冗余、金额保持最小货币单位正数、带 UTF-8 BOM；全部端点登录即用并按租户切片，
  越权与不存在统一 404，生成写审计 `SETTLEMENT_STATEMENT`。控制台结算抽屉加「生成对账单」与历史下载
- M62-4 结算冲红（ADR 0095）：新增 `POST /api/console/settlements/{batchId}/reverse`，把 `SETTLED` 批次置为
  `REVERSED` 并写 `JE-UNSETTLE-<批次号>` 反向凭证（借 1101 渠道应收 / 贷 2201 商户待结算），金额固定取批次净额、
  请求体只收原因（1–200 字）。**这是出账之后唯一的纠错路径**：不改历史分录，只反向抵消；冲红释放明细占用的凭证、
  「同商户同币种同区间唯一」不再把冲红批次算在内，同一区间可重新生成批次再出账。`REVERSED` 为终态，零净额批次
  冲红只转状态不产凭证。账本巡检多认一个前缀（`JE-UNSETTLE-` 的反向凭证比对与孤儿扫描）、`REVERSED` 批次仍在
  结算链覆盖面内；`merchant-balances` 的 `settledMinor` 改为结算类凭证借贷相抵，冲红后自动归零。控制台结算页加
  「冲红」按钮、状态「已冲红」与反向凭证/时间/原因展示
- M62-3 结算链进巡检（ADR 0094）：账本巡检从两条链扩到三条，`JE-SETTLE-<批次号>` 凭证与批次净额逐笔比对，
  复用既有四类差异（`MISSING_ENTRY` / `UNBALANCED_ENTRY` / `AMOUNT_MISMATCH` / `ORPHAN_ENTRY`），只把
  `orderType` 扩成 `PAYMENT` / `REFUND` / `SETTLEMENT`。覆盖面只算净额大于 0 的已出账批次（零额批次按设计无凭证），
  孤儿扫描加第三段 `UNION ALL`；`GET /api/console/billing/ledger-integrity` 的响应多出 `checkedSettlements`，
  控制台巡检页加「已巡检结算批次」并让结算差异跳结算列表
- M62-2 结算出账（ADR 0093）：新增 `POST /api/console/settlements/{batchId}/settle`，把 `CONFIRMED` 批次置为
  `SETTLED` 并写 `JE-SETTLE-<批次号>` 凭证（借 2201 商户待结算 / 贷 1101 渠道应收），登记出账时间。**不调用渠道
  打款**——钱由运营线下划出，端点只登记资金流出，请求体为空、金额固定取批次净额。负净额拒绝（409，留待冲抵），
  净额为零置为已结算但不产生凭证；`SETTLED` 是终态，不能作废。`GET /api/console/billing/merchant-balances`
  的行多出 `settledMinor`，`payableMinor` 改为「收款 - 退款 - 已出账」，否则同一笔钱会被结算两次。控制台结算页
  加「出账」按钮与出账信息展示
- M62-1 结算批次（ADR 0092）：新增 `GET|POST /api/console/settlements`、`GET /api/console/settlements/{batchId}`、
  `POST /api/console/settlements/{batchId}/confirm`、`POST /api/console/settlements/{batchId}/void`，把
  「商户待结算净额」单据化——按商户 + 币种 + 业务日半开区间从账本（`2201`）取凭证，逐笔落明细，
  汇总成 `DRAFT` 批次，确认后进入 `CONFIRMED`。**本步骤只单据化、不动钱**：不写凭证、不改余额、不打款。
  `settlement_item.entry_no` 的部分唯一索引保证同一张凭证不能被两份生效批次占用（作废会释放），
  生成时冲突直接 409 并列出占用凭证号；净额可为负（退款按凭证发生时间归期）。控制台新增「结算」页
- M61-4 商户待结算净额（ADR 0091）：新增 `GET /api/console/billing/merchant-balances`，把账本按商户归集
  ——商户由凭证号反查业务单得到（退款走 `refund_order → payment_order`，退款单不存商户），一行给累计收款、
  累计退款、待结算净额与凭证数，按净额绝对值倒序。孤儿凭证归不了商户，因此各行净额之和可能小于全表
  2201 净额，差额即孤儿。巡检页差异行就地显示该商户待结算净额，查不到显示「未知」而不是 0
- M61-3 全账试算平衡与科目净额（ADR 0090）：新增 `GET /api/console/billing/ledger-trial-balance`，逐币种
  校验全表借方合计等于贷方合计、列出全表借贷不等的凭证（不受逐笔巡检窗口限制），并给出按科目的借贷合计与
  净额——项目第一次有余额视图。`limit` 只限制不平凭证明细条数，聚合结果与之无关；科目中文名走
  `ChartOfAccounts`，未知编码为 `null`。前端并入账本巡检页，不新增路由
- M61-2 巡检补「孤儿凭证」方向（ADR 0089）：新增 `ORPHAN_ENTRY` 差异类型，从 `journal_entry` 出发按凭证号
  剥出单号 `LEFT JOIN` 支付单 / 退款单，业务单不存在即报孤儿——此前「单被误删、凭证还在」在所有视图里
  都看不出来。`LedgerIntegrityView` 增加 `checkedEntries`（看过的凭证条数）；孤儿不参与商户切片（凭证没有
  商户），前端差异行只给纯文本单号不提供跳转。`LedgerIntegrityMonitor` 的 `findings.detected` 改为按枚举
  生成 tag，新类型自动进指标
- M61-1 账本一致性巡检定时化（ADR 0088）：新增 `LedgerIntegrityMonitor`，按 cron（默认每天 04:40，
  `yichen.ledger.integrity.enabled` 默认关闭）跑 M49 的逐笔巡检——直接复用 `ConsoleQueryRepository`
  的扫描实现，不复制 SQL。产出 `yichen.ledger.integrity.{findings,scanned,alerting,enabled}` 四个快照与
  `runs` / `findings.detected{issue}` / `alerts` 三条计数器；差异达阈值时进入告警并写 WARN，恢复写 INFO，
  持续期间只记 DEBUG。只发现不处置：不补账、不开工单、不写审计、不改单据状态。
  `deploy/observability/alerts.yml` 增加 `YichenLedgerIntegrityFindings` 与 `YichenLedgerIntegrityBlind`
- M59-5 `spotless-maven-plugin` 2.44.2 → 3.12.0：插件跨主版本，但格式化内核 `palantirJavaFormat`
  仍固定 2.50.0，`spotless:check` 零差异、全量 `verify`（388 + 11 例）全绿。至此首轮 Dependabot 开出的
  依赖 PR 除「需人工升级的 Docker 基础镜像」外全部处置完毕
- M59-4 第二批依赖升级：`github/codeql-action/upload-sarif` 3 → 4、`archunit-junit5` 1.4.1 → 1.5.1、
  前端 `prettier` 3.10.2 → 3.10.3。`spotless-maven-plugin` 2.44 → 3.12 未纳入：跨主版本会连带改变
  `google-java-format` 版本与全仓格式基线，需单独立项评估
- M60-3 lint 工具与 TypeScript minor 升级（ADR 0087）：`eslint` 9.39 → 10.17、`eslint-plugin-vue`
  9.33 → 10.14、新增显式 `vue-eslint-parser ^10.5.1`、`typescript` 5.6.3 → 5.9.3。`eslint-plugin-vue@10`
  把解析器声明成 peer，不同时显式安装会让 `npm ci` 直接 ERESOLVE；`eslint.config.js` 的 flat config
  写法在 v10 语义未变，零代码改动。TypeScript 只升 minor：`typescript-eslint` 的 peer 上限仍是 `<6.1.0`，
  TS 7 由 Dependabot 忽略。前端四项全绿（173 例、lint、format:check、build）
- M60-2 Vue 运行时与类型检查升级（ADR 0087）：`vue` 3.5.13 → 3.5.48、`vue-router` 4.5 → 5.7.6、
  `pinia` 2.3 → 4.1.1、`vue-tsc` 2.2 → 3.4.4。零业务代码改动——store 是 setup 风格，路由只用
  `createRouter` / `createWebHistory` / `beforeEach` / `:pathMatch(.*)*`，这些在 v5 语义未变。
  `vue-router@5` 的 peer 要求 `vite >=7`，因此本步必须在 M60-1 之后做。前端四项全绿（173 例、lint、
  format:check、build）
- M60-1 前端构建与测试栈升级（ADR 0087）：`vite` 6.4 → 8.4、`@vitejs/plugin-vue` 5.2 → 6.1、
  `vitest` 2.1 → 5.1、`jsdom` 25 → 31。vite 8 默认换用 rolldown 打包，产物体积告警的提示文案随之变化，
  构建输出目录不变。CI 的 `setup-node` 从 20 升到 22（vite 8 要求 `^20.19.0 || >=22.12.0`）。
  前端四项（173 例、lint、format、build）全绿。随包构建用的 `frontend-maven-plugin` 的
  `nodeVersion` 同步从 `v20.18.1` 升到 `v22.23.2`（`npmVersion` 10.9.8）——这一处漏改会让 `docker`
  任务在镜像内构建 console 时失败，与 CI 的 `setup-node` 是两个独立的 node 来源
- M59-3 首批 Dependabot PR 验收：合并 12 个依赖升级 PR——CI actions（`checkout@v7`、`upload-artifact@v7`、
  `setup-java@v6`、`docker/login-action@v4`、`deploy-pages@v5`）、Maven 插件与 wrapper（`jacoco` 0.8.16、
  `surefire` 3.7.0、wrapper 3.10.3）、Spring Boot `4.1.3 → 4.2.1`、Jackson `2.21.8 → 2.23.1`、
  前端 `element-plus` 2.14.10 与 `typescript-eslint` 8.76.0。无业务代码与运行时行为改动，两批各跑一次全量
  验收（388 + 11 例）且 CI 四 job 全绿。Docker 两个基础镜像在 `dependabot.yml` 里 `ignore`：构建镜像升到
  JDK 27 会让 spotless 的 google-java-format 崩溃，且违反「构建与运行同为 JDK 21」与 digest 固定基线，
  改由人工升级（ADR 0085 决策 5）
- M59-2 集成测试共享一个 PostgreSQL 容器：新增 `AbstractPostgresIntegrationTest`，整个 JVM 共用一个容器
  （`protected static final` + static 启动，由 Ryuk 回收，不用 `@Testcontainers` / `@Container`），
  73 个集成测试类改为 `extends`；基类在每个测试方法前按 `information_schema` 动态取表名做
  `TRUNCATE ... RESTART IDENTITY CASCADE` 并重放平台种子（`V7` 的 `MRC-DEFAULT` 与启动时的管理员），
  类间隔离等价于原来的「新容器 + 全量迁移」。容器启动 73 次降到 1 次、迁移 73 遍降到 1 遍，
  修掉 `mvn verify` 一次跑全量时的 `Connection refused` 抖动（ADR 0086）
- M59-1 依赖与漏洞巡检常态化：新增 `.github/dependabot.yml`（maven / npm / github-actions / docker 四个生态，
  每周一跑，Spring、Testcontainers、Jackson、Vue、前端工具链按升级链分组，不开 auto-merge）与
  `.github/workflows/vulnerability-scan.yml`（每天 UTC 19:00、手动、以及 `pom.xml` / 锁文件 / `Dockerfile`
  变更时触发，出 SARIF 传 Code scanning，报告进 job summary 与 artifact，`exit-code: 0` 从不阻断）。
  与 CI `docker` 任务的分工是「发现」对「门禁」；扫描对象是构建出的镜像，与门禁同口径；SARIF 上传
  `continue-on-error`，Security 未开启不会让巡检变红（ADR 0085）
- M58-2 控制台关单入口：新增 `POST /api/console/payments/{id}/close`，复用开放 API 同一用例（先渠道后本地、
  幂等、已支付 409），控制台只补商户切片与审计。商户自助（关单不动钱），越权与不存在统一 404；每次动作写审计
  `PAYMENT_CLOSE`，重复关单也各记一条。支付列表只在 `CREATED` / `PAYING` 行显示「关单」，
  失败（409/502）也刷新列表以反映真实状态（ADR 0084）
- M58-1 未支付支付单的关单：新增 `POST /api/payments/{id}/close`。只处理 `CREATED` / `PAYING`，
  `FAILED` / `CLOSED` 幂等返回、已支付与退款中返回 409（应走退款）。顺序是**先渠道、后本地**（与退款相反）：
  渠道取消成功才落本地 `CLOSED`；渠道拒绝取消返回 409 且本地不动，渠道临时故障返回 502 可重试；没有渠道交易号
  时直接本地关闭。Stripe 关单区分「已 canceled 幂等成功」与「已 succeeded 不可重试」；fake 渠道交易号
  `uncancelable-` 前缀模拟拒绝。关单后迟到的成功通知不会让单据复活，只记 WARN 与
  `yichen_payments_late_callbacks_total`，资金差异由对账 `CHANNEL_ONLY` 暴露（ADR 0083）
- M57-4 批次按渠道筛选：`GET /api/console/reconciliation/batches` 新增 `provider` 等值可选筛选，与 `bizDate`
  相乘定位单批（`(biz_date, provider)` 是唯一键）；未知渠道返回 0 条而不是 400——渠道是数据不是枚举。
  商户视角的计数与明细同步加条件。控制台筛选条改为常驻并加渠道输入框，筛选写进地址栏 `?bizDate=&provider=`，
  换渠道回到第 1 页；不新增索引（唯一约束前缀已可用）。契约只加参数（ADR 0082）
- M57-3 差异工单的处置留痕：`recon_diff_ticket` 加 `resolved_by` / `resolved_at`（Flyway `V28`），与
  `updated_at` 解耦——补写备注也会推后 `updated_at`，不能当处置时间；迁移从 `audit_log` 取最早一条
  `RECON_TICKET_RESOLVE` 回填历史处理人，回填不到保持 `NULL`（前端显示「历史工单」）。写入只在
  `OPEN → RESOLVED` 那一次，重复处理不改写；操作人由调用方传入（控制台取登录用户、开放 API 记 `api`）。
  `GET /api/console/reconciliation/tickets` 新增 `resolvedBy` 精确筛选，工单列表加「处置」列与处理人筛选、
  详情页显示处理人与处置时间；开放 API 契约语义不变（ADR 0081）
- M57-2 重跑对比的历史留痕：新增只增不改的 `recon_rerun_log`（Flyway `V27`），每次重跑在同一事务里记一条
  （两个批次号、四组计数、`truncated`、操作人、时间），两个批次号故意不加外键——旧批次已删、新批次下次重跑
  也会删，它们可能指向不存在的批次。只存计数不存明细。新增 `GET /api/console/reconciliation/rerun-logs`
  （`bizDate` 必填、`limit` 1..200、倒序，仅平台管理员），批次详情页底部加「重跑记录」小节；开放 API 触发的
  重跑操作人记 `api`，开放 API 契约不变（ADR 0080）
- M57-1 对账批次重跑前的差异对比：控制台 `POST /api/console/reconciliation/batches/{batchId}/rerun` 返回
  `{batch, comparison}`，`comparison` 给出 `closed` / `opened` / `changed` / `unchangedCount`，两条恒等式
  （`closed + changed + unchanged = previousDiffCount`、`opened + changed + unchanged = diffCount`）保证数字
  对得上；旧差异项在新批次消失时 `toDiffType=null` 显示「不在本次范围」，不并入已对平；明细每组上限 200 条，
  超限 `truncated=true` 但计数是真实值。开放 API 仍返回 `BatchSummary`，契约与 SDK 不受影响；审计
  `RECON_BATCH_RERUN` 记录四组计数（ADR 0079）
- M56-2 运营总览下钻：概览六块跳列表时带上让数字对得上的筛选——今日支付/退款带 `from/to` 具体业务日、
  对账积压带 `status=OPEN`、Webhook 积压优先 `PENDING` 再 `DEAD`、扣款停滞带 `status=FAILED`；目标页只在
  初始化读一次 URL，之后改筛选不回写，不做跨页筛选记忆、不把概览数字传到目标页比对。纯前端，后端与
  `openapi.yaml` 零改动（ADR 0078）
- M56-1 控制台运营总览：新增 `GET /api/console/overview`，一次返回六个区块——今日支付/退款（笔数、成功、
  失败、成功金额）、对账积压（待处理工单数与最老等待秒数）、账本巡检（扫描条数与差异条数）、Webhook 积压
  （待投递与死信）、扣款停滞（与扣款尝试页同口径）。「今日」按对账时区的半开区间由注入的 `Clock` 算，金额只
  累加成功单据；六块全部复用既有只读投影，不新增表、不写审计，商户用户按本商户切片。控制台默认首页改为
  `/overview`，六张卡片每块只给一个跳转、不放写操作；`ledger` 区块区分「无差异」与「最近无单据可巡检」。
  顺带修掉账本巡检商户分支拼接缺空格导致的 `merchantIdGROUP` 潜伏缺陷（ADR 0077）
- M55-2 工单回指本地单据：`GET /api/console/reconciliation/tickets/{ticketId}` 的响应新增 `localOrder`
  （`kind` / `orderNo` / `status` / `createdAt`），按渠道单号反查本地支付单/退款单，把「发现差异 → 看本地单
  → 定位根因」连起来。反查同时带 `provider` 与商户切片（渠道号列有索引无唯一约束，只按单号会串单），
  命中多条取最新；本地没有这张单（`CHANNEL_ONLY`）返回 `null`，前端显示「无本地单（渠道独有）」并跳
  `payment-detail` / `refund-detail`。退款单的渠道与商户从所属支付单 join，不冗余（ADR 0076）
- M55-1 工单详情与处置时间线：`GET /api/console/reconciliation/tickets/{ticketId}` 一次返回 `ticket`
  （与列表同一投影）、`batch`（原始批次行，不按商户重算）与 `timeline`（来自 `audit_log`，按时间正序，
  没有处理记录为 `[]`）。**不新建工单流水表**：审计已是状态变更的唯一留痕点；也**不给审计页加 target
  过滤**，这个端点替它承担「按工单追溯」。商户用户越权与不存在**统一 404**，无主工单只平台可见；只读不写
  审计。控制台工单列表加「工单号」列点进详情页（工单信息 + 来源批次 + 处理时间线），详情页不放处理按钮
  （处理仍在批次详情与列表）。造数据踩坑：`recon_batch` 的 `matched + diff = total` 约束要求批次摘要与
  插入的工单条数同源，否则断言自相矛盾（ADR 0075）
- M54-1 工单账龄与积压：`GET /api/console/reconciliation/tickets/aging` 给待处理工单的四档账龄
  （`LT_1D` / `D1_3` / `D3_7` / `GT_7`）的条数与金额合计，外加待处理总数与最老等待秒数。四档**固定全量
  返回、0 也在**；`oldestOpenSeconds` 无待处理时为 `null` 而不是 0；账龄基准取注入的 `Clock` 而不是
  SQL 的 `now()`，测试可精确断言每一档；金额口径 `COALESCE(local, channel, 0)` 单侧取值不相加；只统计
  `OPEN`，商户切片沿用 `recon_item.merchant_id`。控制台工单页顶部加「待处理 + 四档」五块积压快照
  （ADR 0074）。本段踩坑：①`? - INTERVAL '1 day'` 里 JDBC 参数类型被推断成 interval，PG 报
  `operator does not exist: timestamp with time zone > interval`，必须写 `CAST(:asOf AS timestamptz)`；
  ②`:merchantId` 后直接接 text block 的 `GROUP BY` 会粘成 `merchantIdGROUP`（AGENTS.md 记过的坑），
  where 两侧显式补 `"\n"`
- M53-2 差异工单批量处理：`POST /api/console/reconciliation/tickets/resolve`，body
  `{ticketIds, remark}`，ids 去重后 1..200、备注 trim 后 1..200 字（批量必留依据，单条端点行为不变）。
  逐条独立、不加事务，返回 `{resolved, skipped, missing}` 三段 id（已处理算幂等跳过，不存在单独列出），
  审计按工单逐条写 `RECON_TICKET_RESOLVE`。**修掉权限缺口**：`tickets/*/resolve` 是精确路径，
  批量端点必须在 `ConsoleSecurityConfig` 里并列声明 `PLATFORM_ADMIN`，否则会落到 `authenticated()`
  让商户关掉任意工单。控制台工单页加勾选列与「批量处理」对话框（只勾待处理行、备注必填、toast 三段
  结果并刷新），新增 `JdbcReconciliationRepository.findTicketsByIds` 用一条 `IN` 查询顶替 N 次单查
  （ADR 0073）
- M53-1 差异工单独立列表：`GET /api/console/reconciliation/tickets` 跨批次分页，`OPEN` 优先排序再按创建
  时间倒序，`status` / `diffType` 等值过滤，商户视角按 `recon_item.merchant_id` 切片（ADR 0072，部分推翻
  ADR 0071 的「不做工单独立页」）。控制台新增 `/reconciliation/tickets` 页面与「差异工单」菜单项，
  路由必须声明在 `reconciliation/:batchId` 之前，否则 `tickets` 会被当成批次号
- M52-2 对账趋势下钻：`GET /api/console/reconciliation/batches` 新增可选 `bizDate`，精确到单个业务日
  而不是区间（ADR 0071）；条件写成 `(CAST(:bizDate AS date) IS NULL OR biz_date = ...)` 而非拼接
  `WHERE`，避开 text block 拼接缺空格只在空条件时暴露的坑。控制台对账页顶部加趋势区（四类差异堆叠柱 +
  批次数 + 未处理工单红点），点有批次的那天锁定业务日、列表出现可关闭的日期标签；`batches = 0` 的柱
  不可点
- M52-1 对账差异按日趋势：`GET /api/console/reconciliation/daily` 每天给出批次数、五种差异条数与当前
  仍 `OPEN` 的工单数（ADR 0070）。按 `recon_batch.biz_date` 归日而不是创建时间——批次能被重跑，重跑不该
  把历史某天的差异搬到今天；以批次为主表左连明细，零差异批次也出现；明细与工单分别按日聚合再左连接，
  避免按工单数放大明细计数；商户视角只数含本商户明细的批次并用内连接，不暴露平台上跑了几个渠道。
  区间语义与支付趋势一致（空日补 0、默认 7 天、上限 92 天、`from > to` 400），`92`/`7` 抽到
  `ConsoleSupport.MAX_TREND_DAYS`/`DEFAULT_TREND_DAYS` 由两个趋势端点共用
- M51-2 列表日期区间与趋势下钻：`GET /api/console/payments` 与 `/refunds` 新增可选 `from` / `to`
  （含端点，ADR 0069），边界按 `yichen.reconciliation.zone` 换算、与按日趋势同一口径，与 `status`、
  `merchantOrderNo`、`paymentId` 可组合；两端都给且 `from > to` 返回 400，校验收敛到
  `ConsoleSupport.requireOrderedDays`。控制台趋势柱变成入口：点实收柱进当天支付列表、点退款柱进当天
  退款列表；两个列表把区间显示为可关闭的锁定标签，关闭只清日期、保留其他锁定（ADR 0069）
- M51-1 支付与退款按日趋势：新增 `GET /api/console/stats/daily`，按业务日返回支付成功（含部分退款、
  已退款）笔数与金额、支付失败笔数、退款成功笔数与金额；日界复用 `yichen.reconciliation.zone` 与日终对账
  同口径，支付与退款在一条 SQL 里 `FULL OUTER JOIN`，空日补 0、区间连续，默认 7 天、上限 92 天；
  只给原始计数不算比率，多币种按分直接相加。控制台支付页顶部加近 7 / 30 天柱状趋势与合计，
  纯 CSS 不引入图表库（ADR 0068）
- M50-3 退款列表按支付单过滤：`GET /api/console/refunds` 新增可选 `paymentId`（与 `status` 可组合），
  越权命中返回空列表而非 404；控制台支付详情加「在退款列表中查看」，列表页以标签锁定「仅看支付单」，
  关闭标签清参数并去掉 URL query（ADR 0067）
- M50-2 支付详情的退款记录：`GET /api/console/payments/{id}` 在原有支付本体字段之外追加 `refunds`
  （向后兼容，契约 `ConsolePaymentDetail` = `ConsolePayment` + `refunds`），只含本支付单的退款、倒序、最多 200 条；
  退款行投影与退款列表共用，控制台支付详情页新增「退款记录」表，退款单号直跳退款详情（ADR 0066）
- M50-1 退款单详情页：新增 `GET /api/console/refunds/{id}`，一次返回退款本体、来源支付单摘要（金额、
  累计退款、可退余额、渠道）与凭证摘要（凭证号 `JE-REFUND-<单号>`、发生时间、借贷合计）。退款单无
  `merchant_id`，商户归属沿支付单继承，越权与不存在统一 404；凭证为空只表示未入账（只有退款成功才记账），
  是否异常交给账本巡检判定。凭证号前缀收敛为 `PaymentPosting` 常量，记账端、巡检与详情三处同源。
  控制台退款列表单号变为链接，巡检页退款差异直跳详情（ADR 0065）
- M48-1 停滞原因到动作的闭环：扣款尝试操作列按归因给一个主按钮——暂停给「恢复订阅」、缺支付方式给
  「去绑卡」（跳订阅详情自动打开换卡对话框）、阶梯耗尽保留「重扣」，等待重试与在途单只给文字提示；
  纯前端改动，开放 API 与后端零变化（ADR 0061）
- M47-2 扣款停滞原因归因：扣款尝试行新增 `stallReason`（`PAUSED` / `IN_FLIGHT` / `NO_PAYMENT_METHOD` /
  `EXHAUSTED` / `RETRY_WAIT`），控制台新增「停滞原因」列，缺支付方式与暂停时不再给重扣入口；
  扣款尝试的 select 列抽成常量，列表与订阅/账单详情共用，避免加字段漏改（ADR 0060）
- M47-1 暂停状态的运营可见性：扣款尝试行新增 `subscriptionStatus`（复用已有 JOIN，零额外查询），
  控制台在订阅号后显示订阅状态、`PAUSED` 行标「暂停冻结」并把「重扣」换成「暂停中」（后端 409 保留）；
  订阅详情在暂停时提示「恢复前不会发起扣款」；账单投影与开放 API 字段不变（ADR 0059）
- M46-2 暂停期间的扣款冻结（ADR 0058，修订 ADR 0057 决策 2）：暂停订阅的未付账单不再参与自动扣款，
  扣款扫描 SQL 排除 `PAUSED`（不占批位），`SubscriptionChargeJob` 在阶梯判断前再判一次 `PAUSED` 作并发兜底；
  暂停期不产生失败尝试、不消耗阶梯，恢复后按剩余阶梯继续，暂停前已耗尽阶梯的恢复后首轮转 `PAST_DUE`；
  人工重扣在暂停时返回 409「订阅已暂停，恢复后才能重扣」；无新端点、无迁移

### 新增

- M49-2 账本巡检页面：控制台新增「账本巡检」（平台管理组，仅管理员），顶部先给已巡检支付单/退款单与
  差异总数、三类差异分桶，下面逐单列出应记金额与凭证借方合计；扫描窗口可在 100/200/500/1000 之间切换；
  页面只读，不提供补账、忽略或标记已处理；支付单可点入详情，退款单提示单号后跳退款列表（ADR 0064）
- M49-1 账本一致性巡检：`GET /api/console/billing/ledger-integrity?limit=` 取最近 N 条成功的支付单与退款单，
  按凭证号规则（`JE-PAY-<单号>` / `JE-REFUND-<单号>`）左连账本，判定 `MISSING_ENTRY`（凭证缺失）→
  `UNBALANCED_ENTRY`（借贷不平）→ `AMOUNT_MISMATCH`（借方合计 ≠ 单据金额）；支付链覆盖 `SUCCEEDED` /
  `PARTIALLY_REFUNDED` / `REFUNDED` 三个状态，部分退款不再漏检；`checkedPayments` / `checkedRefunds` 报扫描
  条数而非差异数；三类分桶固定全量返回；只读、不写审计、不提供补账动作，刻意只给平台管理员（ADR 0063）
- M48-2 扣款停滞概览：`GET /api/console/billing/charge-attempts/summary` 只统计待支付且有扣款尝试的账单，
  一张账单只落一个桶（同一账单多条失败单不把「耗尽」放大），按停滞原因返回账单数与金额合计；五个原因固定
  全量返回、顺序固定。控制台扣款尝试页顶部展示「全部停滞 + 五个原因」六块数字，据此决定先催绑卡还是先恢复
  订阅（ADR 0062）
- M46-1 订阅暂停与恢复：订阅新增 `PAUSED` 状态与控制台 `POST /api/console/billing/subscriptions/{id}/pause|resume`
  （审计 `SUBSCRIPTION_PAUSE` / `SUBSCRIPTION_RESUME`）。只有未登记到期取消的 `ACTIVE` 订阅能暂停，
  暂停后记 `paused_at`、账期冻结且不再自动出账，账期内已开出的账单仍继续扣款；恢复只接受 `PAUSED`，
  当前账期按暂停时长整体顺延，不重开、不折算、不补出暂停期间账单；`PAST_DUE` 恢复仍走扣款成功路径；
  暂停中手动出账 400；三个定时任务代码零改动（V25 加列、V26 重建状态约束）；控制台列表加暂停/恢复按钮
  与暂停状态筛选，详情页展示暂停时间（ADR 0057）
- M45-2 账单金额概览：`GET /api/console/billing/invoices/summary` 一次返回总计与按状态、按类型的分桶
  （`byStatus` / `byKind` 各带数量与金额合计），服务端一条 `GROUP BY` 聚合，不是把当页金额相加；
  筛选支持 `subscriptionId` / `merchantId` / `kind`，商户用户强制本商户；作废账单计入总计并单独成桶；
  控制台账单页顶部展示全部 / 待支付 / 已支付 / 补差四块（ADR 0056）
- M45-1 账单按类型过滤：开放 API `GET /api/subscriptions/{id}/invoices?kind=PERIOD|PRORATION` 与控制台
  `GET /api/console/billing/invoices?kind=` 支持可选 `kind`，不传即不过滤，非法值 400；过滤下推到 SQL，
  `limit` 在过滤之后生效；控制台账单页新增「类型」列（账期 / 补差）与同维度筛选（ADR 0055）
- M44-1 降级立即生效并按剩余时间退差价：`ACTIVE` 订阅降级时，若当前账期账单已支付则立即切换套餐，
  按 `剩余(旧价) - 剩余(新价)` 退差价（按秒折算，不足 1 分不建退款单），退款走既有两阶段链路、
  幂等键 `PLAN-<账单号>-<目标价目ID>`、账本冲回并发送 `refund.succeeded` / `refund.failed`；
  账单不重开、金额与状态不变；可退余额不足返回 409；账单未支付仍按 ADR 0051 期末生效且不退款；
  报价新增 `effective=NOW_REFUND` 与 `refundAmountMinor`（ADR 0054）
- M43-1 撤销待生效的换套餐登记：开放 API `DELETE /api/subscriptions/{id}/plan-change` 与控制台
  `DELETE /api/console/billing/subscriptions/{subscriptionId}/plan-change`（审计
  `SUBSCRIPTION_PLAN_CHANGE_CANCEL`）清空 `pending_plan_code` / 金额 / 价目，套餐与账期不变，
  不产生账单与退款；没有待生效登记时 409；控制台订阅详情待生效行新增「撤销」按钮（ADR 0053）
- M42-3 升级立即生效并按秒折算补差：`ACTIVE` 订阅换到更高价套餐时立即切换并按剩余时间补差，
  生成独立补差账单（`invoice_kind=PRORATION`，V24，账期从变更时刻到当前账期结束、`dueAt` 为变更时刻
  交给自动扣款任务当轮扣款），补差为 0 时不落账单但套餐照常切换；降级仍按 ADR 0051 期末生效、不退款；
  新增报价 `GET /api/subscriptions/{id}/plan-quote` 与控制台
  `GET /api/console/billing/subscriptions/{subscriptionId}/plan-quote`，账单列表与详情带 `kind`
  区分正常账期账单与补差账单（ADR 0052）
- M42-2 订阅换套餐：`TRIALING` 立即切换套餐与金额（试用期未收款，不做折算），`ACTIVE` 登记为待生效
  （`pending_plan_code` / `pending_amount_minor` / `pending_plan_price_id`，V23），到当前账期结束后由计费
  任务切换并按新金额出账——**不折算、不退款、不重开账单**；`PAST_DUE` / `CANCELED`、归档套餐、缺在售价目、
  币种变更、与当前套餐等价一律 409；新增开放 API `POST /api/subscriptions/{id}/plan` 与控制台
  `POST /api/console/billing/subscriptions/{subscriptionId}/plan`（审计 `SUBSCRIPTION_PLAN_CHANGE`），
  订阅详情可看目标套餐、金额与生效时间；控制台订阅详情页新增「换套餐」对话框，非试用/正常计费状态不展示入口
  （ADR 0051）
- M42-1 试用到期收口：新增 `TrialExpiryJob`（`yichen.billing.trial-expiry-cron`，默认每小时第 15 分钟），
  试用到期自动确保当前账期出账——有支付方式的把账单到期时间设成当前时刻交给自动扣款任务，
  扣款成功转 `ACTIVE`；无支付方式的在 `yichen.billing.trial-grace-days`（默认 14 天）内保持 `TRIALING`，
  超期转 `PAST_DUE` 由既有宽限收口取消；状态机新增 `TRIALING → PAST_DUE`，试用期扣款阶梯耗尽也计入逾期；
  新增 `yichen.billing.trial.*` 指标与 `trial.due` Gauge（ADR 0050）
- M41-2 自然月账期：账期单位化（`DAY` / `MONTH`）+ 自然月锚定日，1/31 起的月付订阅按
  1/31 → 2/28 → 3/31 推进；`plan` 的 `period_days` 重命名为 `period_length` 并加 `period_unit`，
  `subscription` 记录账期快照与锚定日（存量为空则沿用等长平移，行为不变）；建套餐请求新增
  `periodUnit` / `periodLength`（`periodDays` 保留为按天别名）；控制台套餐页支持按自然月/按天建套餐，
  订阅详情展示「计费周期」（ADR 0049）
- M41-1 控制台换卡入口：新增 `POST /api/console/billing/subscriptions/{subscriptionId}/payment-method`
  （绑定即替换，响应与审计都不含 token，写 `PAYMENT_METHOD_BIND`；商户用户只能操作本商户订阅，
  只绑定不解绑）；控制台订阅详情页支付方式卡新增「换卡」/「绑定支付方式」对话框（ADR 0048）
- M40-2 控制台迁移入口与批次历史：新增 `GET /api/console/plans/{planId}/price-migrations`
  （`limit` 默认 20，创建时间倒序，带来源/目标版本号与迁移、跳过数，只读不写审计，越权 404）；
  控制台套餐页的价目抽屉新增「迁移历史」表格与「迁移到在售价」入口（仅套餐在售且有已退役版本时出现），
  迁移对话框按最老退役版本预选来源、目标固定在售价目，成功后同批刷新价目、迁移历史与套餐列表
  （ADR 0047）
- M40-1 存量订阅迁移到新价目：新增 `plan_price_migration`（批次）与 `plan_price_migration_item`
  （逐订阅前后金额）两张台账表，新增 `Subscription.reprice`（只换金额快照，不动账期、状态与
  `updated_at`，只允许 `TRIALING` / `ACTIVE`）与 `SubscriptionRepository.findMigratable` /
  `countMigratable` / `updatePrice`；新增 `POST /api/console/plans/{planId}/price-migrations`
  （分批、幂等、写 `PLAN_PRICE_MIGRATE` 审计），只迁 `TRIALING`/`ACTIVE`，来源为空但金额等于来源
  价目的老订阅一并迁移，金额被人工改过的不动；已出账单不重开、不按天折算（ADR 0047）
- M39-2 控制台价目历史与改价：新增 `GET /api/console/plans/{planId}/prices`（价目历史，版本倒序）与
  `POST /api/console/plans/{planId}/prices`（改价，写 `PLAN_REPRICE` 审计），复用价目版本用例并做商户
  归属校验，越权与不存在统一 404；控制台套餐页新增「价目」抽屉（版本、价格、生效/退役时间、在售/已退役）
  与「改价」对话框（预填当前价、按元换算提交、币种沿用套餐），改价后同时刷新抽屉与列表（ADR 0046）
- M39-1 套餐价目版本化：新增 `plan_price` 表（`(plan_id, version_no)` 唯一，部分唯一索引保证同套餐
  只有一个在售价，迁移为存量套餐回填 v1）与 `PlanPrice` 聚合（`ACTIVE → RETIRED` 单向），
  新增 `POST /api/plans/{id}/prices` 改价（同事务退役旧版本、插入新版本并同步 `plan` 投影）与
  `GET /api/plans/{id}/prices` 价目历史；`PlanDetail` 增加 `priceId` / `priceVersion` /
  `priceEffectiveFrom`；按套餐建订阅改从**在售价目**取价并写 `subscription.plan_price_id` 溯源；
  **续费出账仍按订阅金额快照**，改价只影响之后新建的订阅；已归档套餐改价、币种变更、新价与当前价
  相同均 409（ADR 0046）
- M38-2 控制台订阅与账单详情页：新增 `/billing/subscriptions/:subscriptionId` 与
  `/billing/invoices/:invoiceId` 两条路由，订阅详情展示账单统计、支付方式脱敏信息与最近账单/扣款尝试，
  账单详情展示账单本体、来源订阅摘要与该账单全部扣款尝试；订阅列表与账单列表的单号可点入详情，
  详情页之间可互相跳转（账单→订阅、支付单→支付详情）；前端 Vitest 新增 9 例（ADR 0045）
- M38-1 控制台订阅与账单详情：新增 `GET /api/console/billing/subscriptions/{id}`（订阅本体 + 当前支付方式
  脱敏信息 + 账单统计 + 最近 5 张账单与 5 次扣款尝试）与 `GET /api/console/billing/invoices/{id}`
  （账单本体含签发/收款/作废信息 + 来源订阅摘要 + 该账单全部扣款尝试，按时间正序带尝试序号）；
  越权与不存在统一 404，只读不写审计；`ConsoleSecurityConfig` 需把两个详情 GET 显式声明为
  `authenticated()`，否则会落到 `/api/console/billing/**` 的 `PLATFORM_ADMIN` 让商户用户 403（ADR 0045）
- M37-3 控制台套餐页面：新增 `/billing/plans` 路由与「套餐」菜单，页面支持状态筛选的分页列表、
  新建套餐对话框（按元填写、提交转最小货币单位）与行内归档（仅 `ACTIVE` 行，二次确认）；
  套餐语境单独映射 `ACTIVE → 在售`、`ARCHIVED → 已归档`；前端 Vitest 新增 5 例（ADR 0044）
- M37-2 控制台套餐管理：新增 `GET /api/console/plans`（分页，按登录商户切片）、`POST /api/console/plans`
  （归属取登录商户，管理员可指定 `merchantId`，同商户重复 `code` 409）与
  `POST /api/console/plans/{planId}/archive`（归档后不能再建订阅，已归档再归档 400，越权 404）；
  两个写入口写审计 `PLAN_CREATE` / `PLAN_ARCHIVE`；领域与表结构零改动，前端页面留给 M37-3（ADR 0044）
- M37-1 套餐主数据：新表 `plan`（Flyway `V19`，`(merchant_id, code)` 唯一，`ACTIVE → ARCHIVED`），
  新增 `POST /api/plans`、`GET /api/plans`、`GET /api/plans/{id}` 与 `POST /api/subscriptions/from-plan`；
  建订阅时金额取套餐价格快照、账期按 `periodDays` 等长推算、试用按 `trialDays`（≥ 1），
  已归档套餐 409；套餐归商户，商户密钥只能看/用本商户套餐；控制台入口留给 M37-2（ADR 0043）
- M36-2 控制台账单作废：新增 `POST /api/console/billing/invoices/{id}/void`，原因必填（1–200 字），
  账单转 `VOID` 并保留 `voidReason`；存在在途支付单时返回 409（`InvoiceVoidRejectedException`），
  已支付与已作废返回 400；只作用于账单，不动订阅与账本，作废后退出逾期与扣款扫描；审计 `INVOICE_VOID`，
  控制台账单页对未收款账单提供作废入口（ADR 0042）
- M36-1 控制台订阅写操作：新增 `POST /api/console/billing/subscriptions/{id}/cancel`、`/activate`、
  `/invoices`，复用既有订阅用例并传商户作用域，三个动作只要求登录、越权统一 404，分别写审计
  `SUBSCRIPTION_CANCEL` / `SUBSCRIPTION_ACTIVATE` / `INVOICE_ISSUE`；取消语义交给聚合（`ACTIVE` 登记
  到期取消、`TRIALING` 与 `PAST_DUE` 立即取消），同账期重复出账返回既有账单；控制台订阅页操作列
  新增「结束试用」「出账」「取消」（ADR 0041）
- M35-1 控制台订阅与账单只读列表：新增 `GET /api/console/billing/subscriptions` 与
  `GET /api/console/billing/invoices`，商户用户只看本商户、平台管理员可传 `merchantId` 收窄；
  控制台新增「订阅」「账单」两页，订阅行可带订阅号跳转账单列表（ADR 0040）
- M34-1 逾期订阅宽限期收口：新增 `PastDueClosureJob`，`PAST_DUE` 超过
  `yichen.billing.past-due.grace-days`（默认 7 天）的订阅转 `CANCELED`，账单保持 `OPEN` 可人工收款；
  进入逾期时间取 `updated_at`，`grace-days <= 0` 只统计不取消；`findOpenDueBefore` 加
  `JOIN subscription` 并排除 `CANCELED`，修掉僵尸账单占满 `batch-size`；指标
  `yichen.billing.past_due.*` 与 Gauge `yichen.billing.past_due.due`，cron 默认 04:30（ADR 0039）
- M33-2 订阅子树的商户级隔离：商户密钥可调用订阅、账单与支付方式接口，但只能访问本商户资源，
  越权与不存在统一 404；平台全局密钥不受限；控制台扣款尝试按登录商户切片，商户只读，重扣仍限管理员
- M33-1 订阅的商户归属：`subscription` 新增 `merchant_id`（Flyway `V18`，默认 `MRC-DEFAULT`），
  创建订阅时从 API Key 上下文记录归属，账单与自动扣款单沿订阅继承，不再统一记到默认商户

- M32-2 扣款结果未知的只读回查：`PaymentGateway.queryCharge` 按渠道记录的关联单号反查结果
  （Stripe 用 PaymentIntent Search 查 `metadata.orderNo`），覆盖超过 24 小时重放窗口与缺支付方式
  的历史单；收口任务窗口外只回查、永不重放，悬置 Gauge 每轮处理完重算

- M32-1 扣款结果未知的自动收口：`payment_order` 新增 `payment_method_id`（Flyway `V17`），
  `ChargeUnknownResolveJob` 在安静 10 分钟后用原幂等键重放渠道确认结果，成功即回写账本、
  账单 `PAID` 与订阅状态；24 小时窗口外不再重放，以 Gauge `yichen.billing.charge.unknown.parked`
  暴露悬置单。fake 渠道新增 `unknown_` 前缀 token 模拟「渠道已扣款但响应超时」

### 修复

- Actuator 保护兼容 HTTP Basic（密码为运维密钥），供 Prometheus 抓取；Webhook 关闭时
  Outbox 积压告警不再误报
- 发布镜像运行阶段升级 Ubuntu 安全补丁（glibc 2.43-2ubuntu2.8）并移除基础镜像自带、未被 dpkg
  管理的 `pebble`（Go 二进制），清除 Trivy 阻断的 `libc-bin` 与 `stdlib` 两条 HIGH 漏洞
- 控制台构建接入 Maven（`frontend-maven-plugin`）：全新 checkout 下 `mvn package` 即可产出带
  控制台的 jar，发布镜像不再因缺少前端产物而打开空白页；`-Dskip.console=true` 可跳过，
  `.dockerignore` 排除本地产物，保证本地、CI 与镜像构建一致
- 控制台 SPA 深链回退改为资源解析器，`/api-keys`、`/webhooks`、`/audit-logs` 等页面刷新不再 404；
  前端新增页面无需再同步后端路由清单，开放接口与 Actuator 路径仍保持 404
- 创建支付改为先落库 `CREATED` 预占幂等键、再调用渠道：同一幂等键并发请求只产生一条支付单、
  只调用一次渠道；渠道未受理时删除预占单，仍可用同一幂等键重试
- 渠道回调可从 `CREATED` 状态直接推进，覆盖「渠道已受理、本地尚未回写」的窗口；
  并发重复回调按有界重试收敛，不再向渠道返回 409，账本与 Outbox 不会半写
- 账本写入改用注入的 `Clock`（原 `Instant.now()`），凭证创建时间在测试中可固定

### 新增

- 扣款尝试与控制台手动重扣（M31-3）：`GET /api/console/billing/charge-attempts` 分页查看
  订阅扣款尝试（按账单 / 状态过滤，含失败原因与同账单内的尝试序号），
  `POST /api/console/billing/charge-attempts/{paymentOrderId}/retry` 对失败尝试立即重扣一次，
  幂等键 `PAY-<账单号>-M<n>`、不重置阶梯，重扣成功同样把账单置 `PAID` 并恢复订阅；
  两个端点仅平台管理员可访问，重扣写审计 `CHARGE_RETRY`，新增指标
  `yichen.billing.charge.manual_retry`，控制台新增「扣款尝试」页面
- 订阅自动扣款（M31-2）：`PaymentGateway` 增加免密扣款端口（`supportsCharge` + `charge`，
  默认不支持，`fake` 与 Stripe 已实现）；`SubscriptionChargeJob` 扫描即将到期的 `OPEN` 账单，
  用订阅的有效支付方式扣款，成功后账单 `PAID`、订阅恢复 `ACTIVE`，被拒按 `1/3/5/7` 天阶梯重试，
  耗尽后订阅 `PAST_DUE`、账单保持 `OPEN`；渠道结果未知的扣款留在 `PAYING` 交给对账，不自动重扣
- 新增指标 `yichen.billing.charge.succeeded` / `failed` / `pending` / `skipped` / `exhausted` /
  `failures`，cron `yichen.billing.charge-cron` 默认每小时，与计费任务共用调度开关
- 账单付清（自动扣款或人工收款）都会把 `TRIALING` / `PAST_DUE` 订阅恢复为 `ACTIVE`
- 订阅支付方式（M31-1）：新增 `subscription_payment_method` 表（V16，只存渠道 token 与
  `brand` / `last4` / `exp_month` / `exp_year`），提供绑定、查询与解绑接口；绑定新方法自动吊销
  旧方法，同一订阅最多一个 `ACTIVE` 支付方式，查询响应不返回 token

- 账单收款与逾期（M30-3）：`POST /api/invoices/{id}/payments` 为 `OPEN` 账单创建支付单，
  同账单在途单复用不重复下单，账单不可收款返回 409；支付成功回调在同一事务内回写账单
  `PAID` 与支付单号；`InvoiceOverdueJob` 每日扫描逾期账单把 `ACTIVE` 订阅置 `PAST_DUE`，
  可重跑、不改账单状态，指标 `yichen.billing.overdue*`

- 订阅计费任务（M30-2）：`SubscriptionBillingJob` 按等长账期推进到期订阅并自动出账，
  `cancelAtPeriodEnd` 在账期结束时生效；任务可重跑不重复出账，默认不开启调度，
  指标 `yichen.billing.*` 可在 Grafana 上确认任务是否在跑

- 订阅计费第一期（M30-1）：新增 `subscription` / `invoice` 表（V14），提供订阅创建（`TRIALING`）、
  查询、按客户列表、激活、取消与手动出账接口；同一订阅同一账期出账幂等，重复调用返回既有账单号；
  订阅与账单接口仅平台全局密钥可用，商户密钥仍限 `/api/payments**`

- 可观测性闭环：新增退款卡单与对账工单四个积压指标，`docker compose --profile observability`
  可一键拉起 Prometheus 与 Grafana，内置 9 条告警规则与一张总览面板，指标与处置步骤见
  `docs/operations.md`
- Vue3 商户控制台：会话登录、商户与账号管理、支付/退款/对账查询，数据按登录商户隔离
- 新增多商户 API Key：控制台签发与吊销，明文仅返回一次，库中仅保存 SHA-256 摘要
- 开放 API 按密钥归属写入支付单，跨商户查询与退款统一返回 404
- 新增 `merchant`、`app_user`、`merchant_api_key` 迁移（V7/V8）
- 对账明细记录商户归属（V9），控制台对账批次与明细按登录商户隔离，商户可查看本商户切片
- Webhook 商户化（V10）：商户级端点与签名密钥，支付/退款事件携带 `merchantId` 并按其归属路由，
  未配置时回退全局端点；控制台新增 Webhook 配置与投递日志，投递记录按商户隔离
- 控制台对账运营闭环：平台管理员可重跑批次、处理差错工单，登录用户可导出明细 CSV（商户按租户切片）
- 控制台对账运营补完：平台管理员可手动触发对账、查看与导入渠道流水（JSON，幂等）
- 新增代码规范文档 `docs/code-style.md`，覆盖 Java / 前端风格、接口契约、测试与评审清单
- 接入自动化格式检查：Spotless（palantir-java-format）+ Prettier，CI 校验 Java 与前端格式
- 接入 ArchUnit 架构约束测试与 ESLint 基础检查，CI 同步执行
- 接入 JaCoCo 覆盖率报告（CI 上传产物）与前端 Vitest 单元测试
- 代码规范补充日志脱敏与数据库迁移约定，并通过 `.gitattributes` 统一换行
- 操作审计日志：重跑、工单、密钥、Webhook 与流水导入留痕，控制台支持按操作人/动作/商户查询
- 商户与密钥治理（V12）：控制台停用/恢复商户（仅平台管理员），停用后该商户 API Key 调用开放
  接口返回 403；密钥支持可选过期时间，过期后鉴权返回 401；新增密钥轮换接口，旧密钥立即失效，
  新明文只返回一次；以上动作写入审计 `MERCHANT_STATUS_UPDATE` / `API_KEY_ROTATE`
- 商户自助密钥治理：新增 `GET /api/console/api-keys` 查询本商户密钥，商户用户可轮换与吊销
  本商户密钥（越权返回 404，签发仍由管理员执行），控制台新增「我的 API Key」页面
- 控制台登录失败限制：按来源 IP 统计失败次数（默认 10 次 / 5 分钟），超限返回 429 与
  `Retry-After`，登录成功即清零；默认开启，可用 `YICHEN_CONSOLE_LOGIN_LIMIT_ENABLED` 关闭
- 审计日志保留策略：每天分批删除超过保留期（默认 180 天）的 `audit_log` 记录，
  单次运行有批次上限，删除量计入 `yichen.audit.purged`；可用 `YICHEN_AUDIT_RETENTION_DAYS`
  调整，`<=0` 表示永久保留
- 控制台接口按职责拆分：登录、支付/退款查询、对账、商户治理、Webhook、审计日志各自独立控制器，
  抽出共享的租户切片与审计写入组件；对外路径与响应不变
- 控制台会话加固：登录成功后换发会话 ID（防会话固定），会话与 CSRF Cookie 显式声明
  `HttpOnly` 与 `SameSite=Lax`，`Secure` 由 `YICHEN_SESSION_COOKIE_SECURE` 控制，
  会话超时默认 30 分钟
- 新增 `scripts/e2e.sh` 端到端验收脚本：覆盖健康检查、支付创建与幂等、模拟回调、部分/全额退款、
  超额退款拒绝、流水导入、对账重跑与差异工单处理，共 30 项检查
- 前端补齐登录、商户管理、对账批次三个核心视图的 Vitest 用例（登录校验与跳转、商户停用确认、
  批次展示与管理员入口），前端单测增至 26 个；补齐 jsdom 下的 `ResizeObserver` / `matchMedia` 测试环境
- 新增 Maven Wrapper（`mvnw` / `mvnw.cmd`，固定 Maven 3.9.9），新环境克隆后无需预装 Maven；
  README、快速开始、贡献指南与 CI/发布工作流统一改用 `./mvnw`
- 商户维度限流配额：新增 `MerchantRateLimitFilter` 按商户令牌桶计数，只约束商户密钥，
  超限返回 429、`Retry-After` 与固定错误体；配置 `YICHEN_RATE_LIMIT_MERCHANT_REQUESTS_PER_MINUTE`
  默认 0（关闭），平台全局密钥与控制台接口不受影响，指标 `yichen_merchant_rate_limit_rejected_total`
- Webhook 死信重试：控制台可将 `DEAD` 事件重新入队（重置为 `PENDING` 并清零尝试次数），
  商户用户只能重试本商户事件，越权返回 404，操作写入审计 `WEBHOOK_DELIVERY_RETRY`
- Webhook 投递积压概览：新增 `GET /api/console/webhook/deliveries/summary`，按状态返回计数与
  最老待投递时间，按登录商户切片，控制台投递页顶部展示
- 商户配额按商户配置（V13）：`merchant.rate_limit_per_minute` 为空时回退全局配置；新增
  `POST /api/console/merchants/{merchantId}/quota`（仅平台管理员，负数 400、0 与空值存 NULL），
  配额变更即时生效并写入审计 `MERCHANT_QUOTA_UPDATE`；控制台商户列表展示配额并支持编辑
- Webhook 积压告警：`WebhookBacklogMonitor` 定时检查最老 PENDING 等待时间与 DEAD 数量，
  达到 `YICHEN_WEBHOOK_ALERT_PENDING_SECONDS` / `YICHEN_WEBHOOK_ALERT_DEAD_THRESHOLD` 时写日志并置
  Gauge `yichen.webhook.backlog.alerting`、累加 `yichen.webhook.backlog.alerts`；概览接口新增
  `alerting`，投递页顶部提示，不自动重发

### 变更

- 支付单幂等唯一键调整为 `(merchant_id, merchant_order_no, idempotency_key)`，不同商户可使用相同业务单号
- 全局 `YICHEN_API_KEY` 保留并映射默认商户；商户密钥仅可访问 `/api/payments**`，
  对账与调试接口仍要求全局密钥
- 未配置全局密钥且无 ACTIVE 商户密钥时维持开放模式
- 限流新增商户维度：商户密钥请求同时受来源 IP 与商户两层约束，平台全局密钥仅受 IP 限流约束

## [0.1.0] - 2026-12-05

### 新增

- 支付单创建、查询、全额 / 部分退款与渠道回调，支持 Stripe 测试模式和本地 fake 渠道
- 复式记账、并发退款保护、日终对账与差错工单
- 多渠道路由、可重试失败降级、Outbox 出站 Webhook 与崩溃卡单恢复
- Actuator / Micrometer / Prometheus 指标、JSON 结构化日志、Docker Compose 一键部署
- OpenAPI 3 契约、MkDocs 文档站、Java SDK 与 Webhook 验签工具
- GitHub Actions 持续集成、贡献指南、行为准则与安全报告流程
- 可选业务 API Key、独立 Actuator 运维密钥、单实例限流与请求体大小限制
- 标签驱动的 GHCR 镜像与 GitHub Release 发布流程
- Outbox 保留策略：按状态配置保留天数并定时清理，避免事件表无限增长
- 渠道流水持久化（`channel_statement`）与导入接口 `POST /api/reconciliation/statements`，假渠道流水不再随重启丢失
- Stripe 对账接入余额流水（Balance Transactions），映射支付与退款并分页拉取
- 新增 `POST /api/reconciliation/batches/{batchId}/rerun` 重跑批次，补录流水后可闭合差异
- 新增日终对账自动调度 `ReconciliationScheduler`，默认关闭，可配置 cron

### 修复

- 渠道启用配置改为逗号分词精确匹配，`skip-fake` 等值不再误启用渠道
- 渠道异常对外返回通用提示，不再回显渠道响应原文，细节仅记录在服务端日志

### 变更

- 升级 Spring Boot 4.1.3（Spring Framework 7.0.11、Tomcat 11.0.27、Jackson 2.21.8），
  清除镜像扫描中的 spring-webmvc、tomcat-embed-core 与 jackson-core 高危漏洞；
  Testcontainers 保持 1.21.4

### 安全

- 调试支付端点默认关闭，需显式开启
- PostgreSQL 本地端口仅绑定回环地址，应用容器使用非 root 用户
- CI 与发布流程扫描实际运行镜像；存在修复版本的 HIGH / CRITICAL 漏洞会阻断发布
- Dockerfile 与 docker-compose 的基础镜像固定到 digest，保证构建与部署可重复
