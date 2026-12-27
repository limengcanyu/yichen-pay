# ADR 0191：错误响应的 `message` 必须由所有错误出口真实返回，429 / 413 必须显式声明

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M143
- 相关：ADR 0166（错误码表与后端异常映射）、ADR 0189（查询区间必须显式拒绝）、
  ADR 0190（鉴权声明逐操作显式）、ADR 0165（校验脚本的空真）

## 背景

契约里 `ErrorResponse` 是唯一的错误形状：

```yaml
ErrorResponse:
  type: object
  required: [message]
  properties:
    message: { type: string }
```

136 个操作里，除 2xx 与 204 之外，366 个错误响应条目中 356 个引用它（其余是少数内联 `$ref`）。
也就是说，契约对调用方的承诺是：**任何错误响应都有一个 `message` 字段，可以直接展示。**

运行时有四类错误出口，它们的形状并不一致：

| 出口 | 数量 | 实际 body |
|---|---|---|
| `ApiExceptionHandler` 的 `@ExceptionHandler` | 17 个处理器 | `{"message": "..."}` ✓ |
| 四个 servlet 过滤器直接写 `getWriter()` | 4 处（`ApiKeyFilter` 401、`RateLimitFilter` 429、`MerchantRateLimitFilter` 429、`ActuatorSecurityFilter` 401） | `{"message": "..."}` ✓ |
| **`new ResponseStatusException(...)`** | **29 处** | **`/error` 原生体 `{timestamp,status,error,path}`，没有 `message`** ✗ |
| Spring 兜底（未映射路径 404、方法不支持 405、CSRF 拒绝 403、未捕获 500） | 未知 | 同上，没有 `message` ✗ |

前端 `yichen-pay-console/src/api/http.ts` 的 `errorMessage()` 正是按契约写的：

```ts
return error.response?.data?.message ?? error.message
```

读到空就退化成 axios 的英文串（`Request failed with status code 404`）。M141 已经亲身踩过一次：
`requireRange` 第一版抛 `ResponseStatusException(BAD_REQUEST)`，400 生效，但响应体只有
`{"status":400,"error":"Bad Request"}`，参数名不见了，四个新测试当场抓到。当时只改了这一处调用点，
其余 28 处仍然在返回不合契约的错误体。

第二处不一致在状态码集合上：运行时确实会返回 **429**（`RateLimitFilter`、`MerchantRateLimitFilter`、
登录失败限制）与 **413**（`RequestBodyLimitFilter`），而契约里 `429`、`413` 的声明条数是 **0**。
SDK 与任何按契约生成的客户端，碰到 429 只能当未知错误处理，`Retry-After` 更是没有任何地方声明。

## 静默失效在哪

**一、契约说的和运行时做的不一致，而两侧都没有检查。** `OpenApiContractTest` 只反射路径与 HTTP 方法；
`ApiExceptionHandlerTest` 只有一个 502 用例；没有任何测试或脚本问过「所有错误出口的 body 都有 message」。
于是 29 处 `ResponseStatusException` 一直是「400/404 生效了、message 悄悄没了」，直到有人真的去看响应体。

**二、兜底路径天然不合契约，且最容易发生在演示与联调现场。** 打错路径拿 404、用 GET 打 POST 端点拿 405、
CSRF 令牌过期拿 403——这三类都不经过 `ApiExceptionHandler`，body 全是 Spring 原生的
`{timestamp,status,error,path}`。前端页面此时只能显示英文技术串。

**三、运行时会返回的错误码没有出现在契约里。** 429 与 413 是**正常业务会发生**的响应（限流与体上限），
不是异常；不声明意味着「按契约写的客户端在真实流量下遇到未定义响应」。

**四、`Retry-After` 是手写的响应头，契约里零声明。** `RateLimitFilter` 与
`MerchantRateLimitFilter` 都写了这个头，但调用方从契约里读不到它存在。

## 决策

1. **`ResponseStatusException` 交给 `ApiExceptionHandler`。** 新增一个
   `@ExceptionHandler(ResponseStatusException.class)`：状态码沿用 `getStatusCode()`，
   `message` 取 `getReason()`；`reason` 为空时按状态码给中文默认（400 请求参数不合法、
   401 未授权、403 无权限、404 资源不存在、405 请求方法不支持、409 资源冲突、429 请求过于频繁、
   500 服务器内部错误、502 渠道暂时不可用）。29 处调用点一行不改——修一处比修 29 处更不容易漏。

2. **兜底 `/error` 也输出 `message`。** 新增 `ApiErrorAttributes extends DefaultErrorAttributes`
   并声明为 Bean（Spring Boot 的 `ErrorMvcAutoConfiguration` 是
   `@ConditionalOnMissingBean(ErrorAttributes.class)`，自定义即接管）：在原生字段之外补一个
   `message`，取值顺序是「已捕获异常的 message → 按 status 的中文默认」。原生字段全保留，
   契约没有 `additionalProperties: false`，多字段不违约。

3. **契约补 `RateLimited`（429 + `Retry-After` 响应头）与 `PayloadTooLarge`（413）两个复用响应。**
   31 个声明 `ApiKeyAuth` 的开放 API 操作全部补 429（它们都落在 `RateLimitFilter.LIMITED_PREFIXES`
   内）；其中 11 个带 `requestBody` 的再补 413。

4. **新增第 34 个校验脚本 `scripts/check_error_responses.py`**，七段判定：
   - R1 每个 `@ExceptionHandler` 方法构造的 body 必须含 `"message"`；
   - R2 每个过滤器写出的 JSON 字面量必须含 `"message"`；
   - R3 代码里出现 `new ResponseStatusException` 时，必须存在 `@ExceptionHandler(ResponseStatusException.class)`；
   - R4 必须有自定义 `ErrorAttributes` 且写了 `message` 键（兜底出口被显式接管）；
   - R5 契约里所有非 2xx、非 204 响应的 schema 必须能追到 required 含 `message` 的定义（跟随 `$ref` 链）；
   - R6 31 个 `ApiKeyAuth` 操作必须声明 429、其中带 body 的必须声明 413，且 429 必须带 `Retry-After` 头声明；
   - R7 自证计数（ADR 0165）：异常处理器 ≥ 10、过滤器错误体 ≥ 3、错误响应条目 ≥ 300、
     `ApiKeyAuth` 操作 ≥ 31，任何一侧扫到 0 条都不许报 OK。

5. **新增 `ErrorResponseShapeIntegrationTest`**：对 401（无 key）、429（限流）、413（超体）、
   未映射路径 404、方法不支持 405、控制台 `ResponseStatusException` 404 六条真实路径发请求，
   断言 `Content-Type` 是 JSON 且 body 含非空 `message`。

## 取舍

- **不逐个改 29 处 `ResponseStatusException`。** 换异常类型是 29 次机械编辑，每次都给了「下一个 PR
  又新加一处」的机会；一个 `@ExceptionHandler` 覆盖所有现在与将来的调用点，且行为集中在 ADR 里。
- **不把兜底 body 收窄成只有 `message`。** 原生 `timestamp`/`status`/`path` 对排障有用，
  契约没禁止附加字段；收窄会让一部分依赖 `status` 字段的外部脚本失效。
- **429 / 413 只对开放 API 强制。** 控制台前端不按契约生成（自带 axios 拦截器），
  控制台另有登录失败限制与会话语义；把 100+ 个控制台操作也补 429/413 只会让契约膨胀，
  换不来可校验的东西。控制台的错误形状由 R5 兜住（仍是 `ErrorResponse`）。
- **`message` 默认用中文按状态码给。** 用户可见，与既有 `ApiExceptionHandler` 的文案风格一致；
  不返回英文 status text（`Not Found`），也不回显内部异常栈。
- **R4 只要求「存在自定义 ErrorAttributes 且写 message 键」，不验证值。** 值来自 status 映射，
  由集成测试在真实兜底路径上验证，静态脚本不重复做静态推断。

## 已知限制

- `/error` 仍保留 `timestamp`、`status`、`error`、`path` 原生字段，与 `ErrorResponse` 的
  `{message}` 不是严格子集关系，只是超集；严格形状校验需要 `additionalProperties: false`，
  而那样会让原生字段变成违约。
- 未捕获异常（500）返回的 `message` 是固定的中文默认，不包含异常类型与栈；细节只在服务端日志里。
- 控制台端点的 429 / 413 不在契约里声明（见取舍），前端靠 axios 的状态码分支处理。
- 脚本的 R3 是「出现即要求有处理器」的弱判定：把 `ResponseStatusException` 全部换成领域异常后
  R3 会自然满足；它不检查每个调用点选的状态码是否恰当。

## 反向验证

| 段 | 改动 | 期望 |
|---|---|---|
| R1 | 删掉 `badRequest` 里的 `Map.of("message", ...)` 换成 `Map.of()` | 红，指向该处理器 |
| R2 | `RateLimitFilter` 的 body 去掉 `"message"` 键 | 红，指向该过滤器 |
| R3 | 删掉 `ResponseStatusException` 的 `@ExceptionHandler` | 红 |
| R4 | 删掉 `ApiErrorAttributes` 里的 `message` 写入 | 红 |
| R5 | 契约里把某个 400 的 `$ref` 换成无 `required: [message]` 的 schema | 红 |
| R6 | 从 `createPayment` 删掉 429 | 红 |
| R7 | 把某段扫描改成必然 0 条 | 红（空真保护） |
| R8 | 不动任何文件 | 绿 |
