# ADR 0258：控制台 API 客户端调用声明的响应类型必须与契约成功响应接线一致

## 背景

控制台前端 `yichen-pay-console/src/api/console.ts` 的每个导出函数通过 `http.<method><T>` 调用后端，`T` 声明响应体类型。既有守卫在这条链上已经覆盖了多段，但恰好漏掉「调用处的泛型 `T`」这最后一段：

- M94 / ADR 0142 与 M99 / ADR 0147 的 `check_console_api_paths.py` 只核对「方法 + 路径」命中契约，不看泛型；
- M140 / ADR 0188 的 `check_page_items_contract.py` 只核对 `http.get<PageResult<X>>` 的分页 GET 元素，不覆盖普通对象、数组、下载、无响应体，也不覆盖 `http.post<T>`；
- M103 / ADR 0151（M208 / ADR 0256、M209 / ADR 0257 扩展）守的是 `types.ts` 里**类型定义**与契约 schema 的字段名、必填、可空性、字段类型形状；它只问「`ConsolePayment` 这个 interface 写得对不对」，不问「`console.ts` 里这个端点声明的是不是 `ConsolePayment`」；
- M205 / ADR 0253 守的是后端控制器返回 record ↔ 契约 2xx 响应 schema；M206 / ADR 0254 守请求体；两者都不看前端 `console.ts` 的响应泛型。

于是下面这些漂移都会让 TS 编译、mock 单测、lint、build、`OpenApiContractTest` 与既有静态守卫全绿：

- 契约把某个操作的 200 从 schema A 改成 schema B，前端 `http.post<A>` 原封不动：页面拿到缺字段对象，泛型只是编译期幻觉；
- 前端把对象响应换成另一个已有 interface、数组元素换成另一个类型、数组写成单对象、分页 `PageResult<X>` 里装错 `X`；
- 前端在 `http.get<T>` 上省略泛型：axios 返回 `any`，整条响应类型链静默蒸发；
- 契约 204 无响应体，前端却声明对象泛型；契约 CSV / ZIP 下载 `{type: string, format: binary}`，前端却写 `string` 或省略泛型；
- 契约 2xx 的 `$ref` 指到一个 M103 未配对、也没登记豁免的 schema（类型盲区），前端随便写某个类型都能编译通过。

## 决策

**新增第 86 个脚本 `scripts/check_console_response_types.py`，在 CI 的 console job 里运行（脚本总数 85→86、docs 39 不变、console 46→47），逐调用核对 `console.ts` 的 `http.<method><T>` 泛型与契约对应操作的唯一 2xx 成功响应 schema 接线一致。**

- **R1 配对单一来源**：读取 `check_console_types_contract` 的 `ALIASES` 与同名 interface 集合，构建 schema → TS 类型名反查表（当前 121 对：同名 82 + 显式别名 28 组 39 对；一对多只有 `PageResult` ↔ 12 个 `*Page` schema）。别名逐项反证 interface / schema 存在、不与同名撞车、不重复登记；同一 schema 配到多个前端类型直接失败；配对表失效或低于下限 exit 2。
- **R2 函数与调用一一归属**：按 `^export async function` 切块，块内允许 0 个 `http.*` 调用，超过 1 个报红（响应类型无法归属到单一调用）；捕获方法、可选泛型（允许嵌套泛型与空白换行）、模板路径，把 `${...}` 归一化为 `{}` 后拼接 `http.ts` 的 `baseURL`，按「方法 + 归一化路径」查契约操作；路径不命中报红（与 M94 互补，重复兜底）。
- **R3 契约成功响应分类**：
  - 无 `content`（如 204）→ 前端**不得**写泛型；
  - 单一非 JSON 媒体类型且 schema 为 `{type: string, format: binary}` → 泛型必须是 `Blob`；
  - `application/json` + `$ref` 到普通对象 schema → 泛型必须是该 schema 反查到的一个 TS 类型（别名自动认出，如 `RefundDetail → RefundOverview`、`PlanDetail → Plan`）；
  - `application/json` + `type: array` + `items.$ref` → 泛型必须是 `X[]` 或 `Array<X>`，`X` 与元素 schema 反查结果一致；
  - `application/json` + `$ref` 到 `PageResult` 别名列表里的 Page schema → 泛型必须是 `PageResult<X>`，`X` 与 Page schema 的 `items.items.$ref` 元素反查结果一致；
  - 其他形态（inline object、多个 2xx、混合媒体类型、数组 items 缺 `$ref`、Page schema 结构损坏、未知 JSON 形态）显式报红，不静默跳过。
- **R4 自证下限（ADR 0165）**：schema ≥ 150（157）、interface ≥ 120（125）、配对 ≥ 110（121）、显式别名 ≥ 30（39）、导出异步函数 ≥ 95（102）、http 调用 ≥ 95（102）、对象响应 ≥ 65（72）、数组响应 ≥ 8（10）、分页响应 ≥ 10（12）、下载响应 ≥ 4（5）、无响应体 ≥ 2（3）；低于下限 / YAML 或 TS 解析失败 / 配对表失效 exit 2，响应类型不一致 exit 1。
- **只守 `http` 泛型，不绑外层函数返回类型**：5 个下载函数的签名是 `Promise<void>`（内部 `http.get<Blob>` 后触发浏览器下载），外层返回 `void` 与调用泛型 `Blob` 是不同事实；若强求两侧相等会误报。响应类型链以 axios 调用泛型为唯一约束点。
- **复用 M103 配对表**：不新建第二张别名表，新增配对/改名统一在 M103 `ALIASES` 登记；M210 移除 `OpenPaymentDetail` 的未配对豁免后，它通过同名自动进入 M103 / M208 / M209 / M210 的全部校验。

## 修正的真实漂移

首跑基线抓到 **1 处真实不一致**，修完归零：

- `POST /api/console/payments/{orderNo}/close` 契约 200 响应是 `$ref: '#/components/schemas/OpenPaymentDetail'`，`PaymentApplicationService.PaymentDetail` 返回该结构（不含 `merchantId`、不含 `refunds`）；但 `console.ts` 的 `closePayment` 声明为 `http.post<ConsolePayment>`，页面会以为拿到带商户号与退款列表的完整支付单。
- 修法：`types.ts` 新增 `OpenPaymentDetail` 接口（字段与契约同名 schema 完全一致：`id` / `merchantOrderNo` / `amountMinor` / `currency` / `status` / `provider: string | null` / `channelTradeNo?` / `refundedMinor` / `createdAt` / `updatedAt`）；`console.ts` 的 `closePayment` 返回类型与 `http.post` 泛型改为 `OpenPaymentDetail`；`check_console_types_contract.py` 从 `UNPAIRED_SCHEMAS` 删除 `OpenPaymentDetail`（原注释「控制台前端不消费」不成立）。
- 连带数值变化：M103 同名结构 81→82、TS interface 124→125、字段 849→859、契约未配对 schema 37→36；M208 必填字段 685→694、required+nullable 16→17；M209 配对 120→121、字段 849→859、标量 739→749、nullable 155→157。

其余 101 个调用全部与契约成功响应一致（对象 71 + 数组 10 + 分页 12 + 下载 5 + 无响应体 3 + 修复后对象 72）。新脚本首跑基线：

```
[OK] 控制台 API 客户端响应类型与契约成功响应逐调用一致：
  102 个导出异步函数 / 102 个 http 调用：对象 72 / 数组 10 / 分页 12 / 下载 5 / 无响应体 3
  响应类型按 M103 配对表反查（121 对：同名 82 + 显式别名 39 对），分页元素按 Page schema items.$ref 反查
```

## 反向验证

`/tmp/m210_rev.py` 共 54 项全部符合预期：基线 / 复位 2（exit 0）+ 正对照 6（exit 0）+ 变异 26（exit 1）+ 退化 20（exit 2）。

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| BASELINE / RESET | 当前仓库状态 | exit 0：102 函数 / 102 调用：对象 72 / 数组 10 / 分页 12 / 下载 5 / 无响应体 3 |
| P01–P04 | 泛型前后空白、`Array<Merchant>` 等价写法、分页泛型内空白、路径双引号 | exit 0：等价写法不误报 |
| P05 | 下载函数外层签名改 `Promise<Blob>`（内部 `http.get<Blob>` 不变） | exit 0：只核 http 泛型 |
| P06 | 契约仅改响应描述文字（含 YAML 重排） | exit 0：不误报 |
| V01 / V02 | 对象泛型换另一已有类型 / 省略泛型 | exit 1：契约 schema 与前端类型不一致 / axios 返回 any |
| V03–V05 | 数组元素换类型 / 数组写成单对象 / 省略泛型 | exit 1：数组元素 / 形态不一致 |
| V06–V08 | 分页元素换类型 / 写成单对象 / 省略泛型 | exit 1：分页元素 / 泛型不一致 |
| V09 / V10 | 下载泛型 `Blob→string` / 省略泛型 | exit 1：下载必须 `Blob` |
| V11 | 无响应体操作误写泛型 | exit 1：204 不得有泛型 |
| V12 | 对象别名目标换成另一结构（`RefundOverview→ConsoleRefund`） | exit 1：按别名反查后仍不一致 |
| V13 / V14 | 路径不在契约 / 方法与契约不符 | exit 1：契约无对应操作 |
| V15 | 单函数内出现两个 http 调用 | exit 1：响应类型无法归属单一调用 |
| V16 | 契约关单 200 `$ref` 换 `PaymentDetail` | exit 1：前端 `OpenPaymentDetail` 不再匹配 |
| V17–V19 | 契约分页元素换 `Refund` / 数组 items 换 schema / 下载去掉 `format: binary` | exit 1：响应接线或形态不一致 |
| V20 / V21 | 契约给 204 加响应体 / 契约去掉对象响应体 | exit 1：两端无泛型/有泛型反向 |
| V22 / V23 | 契约响应 `$ref` 指向未配对 schema / inline object 不支持形态 | exit 1：显式报盲区或要求扩展解析器 |
| V24–V26 | 契约多一个 2xx / 多一种媒体类型 / 数组 items 缺 `$ref` | exit 1：不静默跳过 |
| D01–D11 | 十一个自证下限常量逐个抬到 9999 | exit 2：门槛退化 |
| D12–D14 | 别名指向不存在的 interface / 不存在的 schema / 反向映射冲突 | exit 2：配对表失效 |
| D15 | 契约 YAML 损坏 | exit 2：YAML 解析失败 |
| D16 / D17 | `types.ts` 解析不到 interface / `console.ts` 解析不到导出函数 | exit 2：解析器退化 |
| D18 | 10 个 http 调用改写成 `client.`（调用数 92 < 95） | exit 2：触发调用数下限 |
| D19 / D20 | M103 `PageResult` 登记名失效 / 契约 Page schema 结构损坏 | exit 2：分页配对或结构失效 |

## 关键取舍

- **不把外层函数返回类型作为判据**：`Promise<void>` + 内部 `http.get<Blob>` 的下载函数是合法写法，外层返回类型可能做后续加工（返回 URL、void 等），真正承载响应类型的是 axios 调用泛型；绑外层会制造误报。
- **契约响应形态只认五类显式形态**：无 content、二进制字符串、JSON 对象 `$ref`、JSON 数组 `items.$ref`、JSON 分页 `$ref`。新形态（inline object、oneOf 等）直接报红，宁可要求扩解析器，也不静默放过。
- **引用 M103 一张配对表**：`console.ts` 的泛型 → schema 反查与 `types.ts` 字段比对共用同一份 `ALIASES` 与同名集合；如果只在前端调用处另写一套别名，两处会各改各的。
- **不动 M140**：分页 GET 的元素别名表（`ChannelStatementRow → ChannelStatement` 等）与 M103 别名表是两条不同口径，M210 反向读契约 Page schema 的 `items.items.$ref`，两者重叠但各自独立成网；后续如需收口，应由专门 ADR 合并，不在本期夹带。

## 已知限制

- 只覆盖 `console.ts` 里的 `http.<method>` 调用；组件内直接 import `axios` 或 `http.ts` 里自定义封装的调用不在范围。
- TS 侧泛型只识别本仓实际使用的形态（`T`、`T[]`、`Array<T>`、`PageResult<T>`、`Blob`）；新增嵌套泛型或交叉类型会报红要求扩展解析器。
- 不检查 `http.ts` 拦截器运行期把错误响应转成什么形状，也不检查 `Promise` 外层返回类型与调用泛型的业务加工关系。
- 契约数组的元素只支持 `items.$ref`（不接受 inline object / oneOf / 标量数组，当前契约没有标量数组响应）；下载响应只支持单一非 JSON 媒体类型的 `{type: string, format: binary}`。
- 不覆盖请求体字段（M152 / M206 与 M109 已守）与查询参数（M111 / M141 / M178 已守）。

## 影响

- 新增 `scripts/check_console_response_types.py`；`.github/workflows/ci.yml` 的 console job 增加一步。
- 修改 `yichen-pay-console/src/api/types.ts`（新增 `OpenPaymentDetail`）、`yichen-pay-console/src/api/console.ts`（`closePayment` 泛型与返回类型）、`scripts/check_console_types_contract.py`（移除 `OpenPaymentDetail` 未配对豁免）。
- `docs/operations.md` 增加 M210 节与脚本总数 / job 分布 / 序号 / 当前实测（85→86、console 46→47、序号 26–86），并同步 M209 之后变化的 M103 / M208 / M209 数值；`docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md` 登记 M210 / ADR 0258。
- 脚本总数 85→86，CI job 分布 docs 39 + console 47，序号 26–86。
