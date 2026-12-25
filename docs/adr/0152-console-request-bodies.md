# ADR 0152：控制台写操作的请求体必须三方一致（前端发出的键 / 契约 schema / 后端 record）

- 状态：已采纳
- 日期：2026-12-25
- 关联：ADR 0142（前端路径命中契约）、ADR 0147（方法 + 路径二元组）、ADR 0151（控制台响应字段一致）、
  ADR 0046（账期用 periodUnit + periodLength）

## 背景

ADR 0142 / 0147 守住了「这个接口存在、方法对不对」，ADR 0151 守住了**响应**字段。剩下的
**请求体**一路没人看：

- `@RequestBody` 绑定 record 时，Spring 对**不认识的键直接忽略**。前端把 `reason` 写成 `note`、
  或契约文档写 `reason` 而后端叫 `note`，HTTP 全绿：页面提示成功、后端该字段是 `null`；
- 前端 270 例单测把 `http` 全 mock，断言的是测试自己构造的对象，键名写错跟着一起错；
- `vue-tsc` 只保证「前端内部自洽」：`CreatePlanInput` 少一个后端要的字段，编译期看不出来；
- 契约侧 `OpenApiContractTest` 只反射控制器映射的路径与方法。

控制台的写操作有 26 个（`POST` / `PUT`），全在 `/api/console/**`。三方（前端发出的键、契约 schema、
后端 record）都靠人肉抄，抄错一次就静默一次。

## 决策

新增 `scripts/check_console_request_fields.py`（纯 stdlib），以 **「方法 + 路径」** 为唯一锚点对齐三方，
不猜类型名（`ConsoleLoginRequest` ↔ `LoginRequest`、`AddPlanPriceRequest` ↔ 两个不同的 record 都真实存在）：

1. **前端**：扫 `yichen-pay-console/src/api/console.ts` 的每个 `http.post/put/patch` 调用，取第二实参——
   - 对象字面量 → 直接取键（支持简写 `{ remark }`、`{ rateLimitPerMinute }`）；
   - 标识符 → 回溯到所属 `export function` 的形参类型：内联对象类型取键、类型名查 `types.ts`
     （`extends` 递归合并，与 ADR 0151 同一口径）、`X[]` 取 `X` 且标记数组形态；
   - `null` / 缺省 → 无请求体；
   - **`get` / `delete` 的第二实参是 axios config，不是请求体**，一律判无体。
2. **契约**：该操作 `requestBody` 指向的 schema（数组时取 `items`），取 `properties` 键；同时读
   `required: false`。
3. **后端**：`@PostMapping` 等方法签名里的 `@RequestBody Type`，`Type`（含 `List<X>` 的 `X`）从
   `src/main/java/**` 的 `record` 定义取组件名。

判定：

- 契约有 `requestBody` ⇔ 后端有 `@RequestBody`（排除 `@RequestBody String` 的原始报文）；
- 契约声明 `required: false` 时，前端不传视为合法；`required` 缺省时前端必须传；
- 前端传了体而契约没写 `requestBody` 也报（多发的体没人认）；
- 三方两两字段集合相等，形态（数组 / 对象）一致。

守卫（`MIN_CALLS=80` / `MIN_WRITE_BODIES=20` / `MIN_SPEC_BODIES=20` / `MIN_BACKEND_BODIES=20`）防止
解析器静默退化。

**显式豁免**：`ALLOWED_FRONTEND_OMIT` 允许「契约与后端有、前端不发」的字段，必须写理由，且**豁免没命中
差异就报失效**（同 ADR 0146 的 `compose-default-ok` 精神）。当前只有一条：

- `POST /api/console/plans` 的 `periodDays`：ADR 0046 起账期用 `periodUnit + periodLength`
  （`PlanController.resolvePeriod` 里 `periodLength` 优先、`periodDays` 兜底），控制台表单只发新字段；
  开放 API 保留旧字段兼容外部调用。

CI 加在 console job「校验前端类型与响应契约字段一致」之后。

## 关键取舍

1. **锚点是方法 + 路径，不是类型名**。三方名字本来就不同（前端 `CreatePlanInput`、契约
   `CreatePlanConsoleRequest`、后端同名 record），靠名字配对会把正确的东西判成错。路径是三方都有的、
   唯一的公共事实。
2. **只做控制台**。前端只有 `api/console.ts` 一个源；开放 API 的调用方不在本仓，无「前端」可比，
   那一侧由 ADR 0151 的同名结构比对 + 契约评审守住。
3. **只比键名，不比类型、必填、可空与校验注解**。`@NotNull` 与 schema `required` 的对齐需要注解处理器，
   收益低于复杂度；键名错误才是静默绑定的主因。
4. **前端数组形参**（`inputs: StatementImportInput[]`）要求契约同为数组 `items`，避免「发数组、
   后端收单对象」这类形态错配。
5. **白名单只有原始报文**：`@RequestBody String`（渠道通知）没有结构化字段，不参与比对。

## 已知限制

1. 前端请求体若用展开运算符（`{ ...payload }`）或先构造再传入的局部变量，静态判定不了，脚本会**列出**
   而不是静默跳过——目前一处都没有。
2. 只有「函数形参直接透传」这一种来源能回溯；`const body = {...}; http.post(url, body)` 会被判为
   「第二实参不是标识符或字面量」并要求改用受支持的写法（或扩展脚本）。
3. 字段类型、`required`/`nullable`、Java 校验注解不在校验范围（见取舍 3）。
4. `console.ts` 之外的直连 `http` 调用（视图内 `axios` 或 `http.ts` 自身）不在范围。
5. 后端 `@RequestBody` 参数若是普通 class（不是 record），会报「无法比对字段」——本仓全是 record。

## 验证

- 首跑 `[FAIL]` 报 3 处，逐条核后确认 **0 处字段缺陷**，两条是设计内差异：
  `POST /api/console/api-keys/{id}/rotate` 契约 `required: false`、前端不传（已作为通用规则支持）；
  `POST /api/console/plans` 的 `periodDays`（已落显式豁免）。另修掉两个自己解析器的错：
  ① 把 `get`/`delete` 的第二实参（axios config）当成请求体，导致 42 处 GET 被判有体；
  ② 对象类型用换行分隔字段时 `code: string; name: string` 只取到第一个键。
- 终态 `[OK]`：`契约 26 个 requestBody、后端 26 个 @RequestBody、前端 25 处带体调用，字段两两相等`，
  其中 1 个操作 `required: false`、1 条显式豁免。
- 反向验证六处全红，还原后全绿：
  1. 契约 `CreateMerchantRequest` 删 `name` → 契约 ↔ 后端、契约 ↔ 前端各报一次；
  2. 后端 `VoidInvoiceRequest.reason` 改 `note` → 4 条（契约 ↔ 后端两条、后端 ↔ 前端两条）；
  3. 前端内联 `{ reason }` 改 `{ why: reason }` → 契约 ↔ 前端、后端 ↔ 前端各两条；
  4. 前端 `CreatePlanInput` 删 `code` → 契约 ↔ 前端、后端 ↔ 前端各一条（豁免不误报失效）；
  5. 契约删 `POST /api/console/users` 的 `requestBody` → 「契约没有 requestBody，后端有 @RequestBody」；
  6. 后端 `CreatePlanConsoleRequest` 删 `periodDays` → 契约 ↔ 后端一条 + 豁免失效一条。
