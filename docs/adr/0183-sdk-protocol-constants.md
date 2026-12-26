# ADR 0183：SDK 与后端之间的协议常量必须两侧一致

- 状态：已采纳
- 日期：2026-12-26
- 里程碑：M135
- 相关：ADR 0142 / 0147（前端调用命中契约）、ADR 0160 / 0161（路径变量）、ADR 0181（文档表格）、
  ADR 0182（e2e 脚本端点）、ADR 0165（校验脚本的空真）

## 背景

`yichen-pay-sdk` 是 M5 交付的对外接入包，是接入方唯一会碰的代码。它把与服务端之间的协议**手抄**了一遍：

| 协议项 | SDK 侧 | 后端侧 |
|---|---|---|
| 三个端点 | `YichenPayClient` 里 `execute("POST", "/api/payments", …)` 等 3 处拼接 | `docs/openapi.yaml` |
| API Key 头名 | `API_KEY_HEADER = "X-API-Key"` | `ApiKeyFilter.HEADER_NAME = "X-API-Key"` |
| Webhook 签名前缀 | `WebhookSignatureVerifier.PREFIX = "v1="` | `WebhookDispatcher` 里 `.header("X-Yichen-Signature", "v1=" + signature)` |
| 签名算法 | `Mac.getInstance("HmacSHA256")` | `WebhookSigner` 里 `Mac.getInstance("HmacSHA256")` |

两侧都是字符串字面量，没有任何东西在比对。而 SDK 的 11 个测试用的是本地 `HttpServer` 桩，桩对**任意
路径与头名都返回 200**——这正是问题被藏住的地方：M113 把契约里的 `{id}` 改成 `{orderNo}`、后端把某个
头名改一个字，SDK 侧编译通过、单测全绿、示例照跑，接入方一上线就是 404 或 401。

三处后果的各不相同，但都静默：

1. **端点漂移** → 接入方全部 404。SDK 是自己拼路径（`"/api/payments/" + paymentId`），后端改路由
   或加版本前缀，SDK 不会跟着变；
2. **API Key 头名漂移** → 全部 401。后端 `ApiKeyFilter` 读不到头就按「未带密钥」处理，
   SDK 还在happy path 发一个没人认的头；
3. **签名前缀 / 算法漂移** → 接入方验签全部失败，而验签失败通常是「记一条日志、照常入账」，
   等于把防重放与防伪造悄悄关掉。

## 决策

新增 `scripts/check_sdk_protocol.py`（第 28 个校验脚本）：

- **R1 SDK 端点命中契约**：解析 `YichenPayClient` 里每个 `execute("METHOD", <expr>, …)`，
  把 `<expr>` 渲染成路径模板——字符串字面量原样保留、非字面量的标识符/方法调用一律渲染成 `{}`——
  然后按「方法 + 归一化路径」命中契约。现状 3 处：
  `POST /api/payments`、`GET /api/payments/{}`、`POST /api/payments/{}/refunds`。
- **R2 三条字面量对必须相等**：API Key 头名（SDK 常量 ↔ `ApiKeyFilter.HEADER_NAME`）、
  签名前缀（SDK `PREFIX` ↔ dispatcher 里的 `"v1="`）、HMAC 算法（两侧 `Mac.getInstance("…")` 的取值集合）。
- **R3 每一对的两侧都必须抽到**：抽不到不属于「一致」，属于「解析口径失效」，直接报红。
  这条防的是「把一个字面量改成从配置读，脚本读空后两边都空、于是相等」这种假绿（ADR 0165 同族）。
- 结构守卫：`execute` 调用数不得少于 3，端点集合不得少于 3 个。

## 实现

- 新增 `scripts/check_sdk_protocol.py`，只读；
- `.github/workflows/ci.yml` 的 console job，排在 `check_e2e_endpoints` 之后（这两个都在
  「对外的调用方」这一侧，一个守 shell、一个守 SDK）；
- `docs/adr/index.md` 追加本行。

实现细节：

- **切 `execute(` 的参数用括号平衡扫描，不用正则**：第三个参数是 `new TypeReference<IdResponse>() {}`，
  里面带泛型尖括号与匿名类花括号，非贪婪正则会在第一个 `,` 处切错；
- 路径渲染遇到方法调用（`String.valueOf(id)`）也渲染成 `{}`——它就是一个运行时值；
- 契约解析展开 `$ref: '#/components/parameters/X'`；归一化撞键直接 `SystemExit` 报歧义。

## 取舍

**为什么不做「SDK 的响应模型字段必须命中契约 schema」。** `PaymentDetail` / `IdResponse` 的字段
与契约 schema 的比对是下一个自然目标（`FAIL_ON_UNKNOWN_PROPERTIES` 被关掉，字段被改名后基本类型会静默
变 0），但它需要「SDK 类 ↔ 契约 schema 名」的映射表、以及与「契约必填 vs 记录组件可空」的对应规则，
是独立一件；塞进这一期会让反向验证从 6 段涨到 12 段，反而不好确认每条断言真的独立成立。

**为什么不做签名互通的跨模块行为测试。** 那是最强的形式（服务端 `WebhookSigner.sign` 的输出喂给 SDK
`WebhookSignatureVerifier.verify` 必须通过），但它要求在 app 的 test 里引入 sdk 依赖，并且要造时间窗口、
密钥与 body 三组数据；与静态守卫是互补而非替代，留给独立一期。本期先把「字面量一致」这一层锁住：
它能覆盖算法名、前缀、头名、路径四项，成本极低。

**已知限制。** ① 只比字面量，不比签名原文的拼接方式（`timestamp + "." + body` 在两侧各写一遍，
本期不做文本判定——它更适合将来的行为测试）；② 不覆盖响应模型字段；③ SDK 侧没有 Webhook 头名常量
（`X-Yichen-Signature` 只出现在 javadoc 里），所以头名只有后端一处，无可比对，属真实缺口而非漏检，
记在这里待行为测试补。

## 反向验证

六段，每段改一处、确认红且文案指向该处，恢复后回绿：

1. `execute("POST", "/api/payments", …)` 改成 `"/api/payment"` → R1；
2. `execute("GET", "/api/payments/" + paymentId, …)` 的方法改成 `"POST"`（路径对、方法错）→ R1；
3. SDK `API_KEY_HEADER` 改成 `"X-Api-Key"` → R2 头名；
4. 后端 `ApiKeyFilter.HEADER_NAME` 改成 `"X-Merchant-Key"` → R2 头名（证明两侧任一侧改动都报）；
5. SDK `PREFIX` 改成 `"v2="` → R2 前缀；
6. 把后端 `WebhookSigner` 的 `Mac.getInstance("HmacSHA256")` 改成读配置（抽不到）→ R3 解析口径失效。
