# ADR 0203：契约声明的拒绝响应必须覆盖代码里真实存在的拒绝出口

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M155
- 相关：ADR 0191（错误响应的 `message` 必须由所有出口真实返回，本 ADR 修正其 R6 判据）、
  ADR 0190（契约的鉴权声明必须逐操作显式）、ADR 0005（限流与请求体上限）、ADR 0025（登录失败限流）、
  ADR 0165（校验脚本的空真）

## 背景

拒绝响应这件事有三份互相独立的「知识」，各自都很正经，但没有任何东西比对它们：

1. **代码里真的会返回什么码**：`RequestBodyLimitFilter` 超限写 413、`RateLimitFilter` 与
   `MerchantRateLimitFilter` 超配额写 429、`ConsoleLoginAttemptLimiter` 抛异常由
   `ApiExceptionHandler` 映射成 429、`ApiKeyFilter` 与 `ActuatorSecurityFilter` 缺密钥写 401、
   `ConsoleSecurityConfig` 未登录写 401。
2. **契约里承诺了什么码**：`docs/openapi.yaml` 每个操作的 `responses`。
3. **谁在检查这两件事**：`check_error_responses.py`（ADR 0191）的 R6。

R6 的判据写的是「**声明了 `ApiKeyAuth` 的操作**必须声明 429，带 `requestBody` 的还要 413」。
这个判据把「限流」和「请求体上限」两件事错误地绑在了**鉴权方式**上，而两个过滤器的覆盖范围与
鉴权方式毫无关系：

| 出口 | 真实覆盖范围 | R6 认为的覆盖范围 |
|---|---|---|
| `RequestBodyLimitFilter` | `shouldNotFilter` 只判 `maxBytes <= 0`，**任何带请求体的请求**都可能 413 | 只有 `ApiKeyAuth` 操作 |
| `RateLimitFilter` / `MerchantRateLimitFilter` | `ApiPaths.PROTECTED`（后者是前者子集） | 与前者相同，恰好对得上 |
| `ConsoleLoginAttemptLimiter` | 登录端点，**不在** `PROTECTED` 里 | 完全没被要求 |

于是三处缺口同时存在，而且构建全绿：

- **带请求体的 38 个操作里 27 个没声明 413**：控制台 27 个写操作全部漏掉，外加公开的
  `POST /api/notifications/{provider}`（它没有 `ApiKeyAuth`，签名校验失败也可能在读到超长 body 之后）。
  调用方按契约生成客户端，会以为这些端点不会因为请求体太大被拒；真正的 413 是
  `{"message":"请求体超过允许大小"}`，而文档里连这个码都没有。
- **`POST /api/console/auth/login` 缺 429**：它是唯一「不在 `PROTECTED` 里却真的会 429」的端点
  （ADR 0025 登录失败限流），契约只写了 200 / 401。
- **10 个最核心的开放 API 声明了 429 却没声明 401**：`POST /api/payments`、
  `GET /api/payments/{orderNo}`、退款、关单、`/api/reconciliation` 三件、
  `POST /api/dev/payments/{orderNo}/pay`。契约看不出要带 `X-API-Key`——**鉴权要求是隐形的**。

补前实测（`/tmp/openapi_before.yaml` 统计）：136 个操作、38 个带请求体、31 个 `ApiKeyAuth`，
413 声明 11 个（缺 27）、429 声明 31 个（缺登录端点 1 个）、401 声明 124 个（缺 10 个）。

再往下一层看，还有一件更麻烦的事：**「这个码只能由这个组件产出」从来没有被断言过**。
`ADR 0191` 保证了「所有出口都带 `message`」，但只要有人在新控制器里自己 `response.setStatus(413)`，
那一处就会绕开 `StatusMessages` 的兜底文案与 `ErrorResponse` 的形状，而所有脚本照旧全绿。
本期把出口清单本身作为判据的一部分。

## 决策

### 一、契约补齐 76 行，全部 `$ref` 到既有组件

| 码 | 处数 | 复用组件 | 覆盖对象 |
|---|---|---|---|
| 401 | 10 | `Unauthorized` | 声明了 `ApiKeyAuth` 却没写 401 的开放 API |
| 413 | 27 | `PayloadTooLarge` | 带 `requestBody` 却没写 413 的操作（控制台写操作 + 通知回调） |
| 429 | 1 | `RateLimited` | `POST /api/console/auth/login` |

不新增任何组件、不改任何 schema：`Unauthorized` / `PayloadTooLarge` / `RateLimited` 三个共享响应
在 ADR 0191 就已存在并 `$ref` 到 `ErrorResponse`（`message` 必填），`RateLimited` 还带
`Retry-After` 头。补完之后：413 声明 38（= 带请求体操作数）、429 声明 32、401 声明 134，缺口归零。
插入按 responses 块内**状态码数值升序**（YAML 映射本无序，但人工 review 时升序可读）。

补契约本身**不改变运行时行为**，改变的是「调用方能看见什么」——这与 ADR 0201「补键不改行为、
只改可发现性」是同一类修正。

### 二、新增第 46 个脚本 `check_reject_coverage.py`，六段

| 段 | 判据 | 反向 |
|---|---|---|
| R1 | 每个带 `requestBody` 的操作必须声明 413 | 声明 413 但没请求体 → 死声明 |
| R2 | `ApiPaths.PROTECTED` 内每个操作必须声明 429；登录端点必须声明 429；`RateLimited` 必须声明 `Retry-After` | 声明 429 却既不在 `PROTECTED`、也不是登录端点 → 没有出口会产生它 |
| R3 | 每个声明 `ApiKeyAuth` 的操作必须声明 401 | 不做反向（见取舍） |
| R4 | 413 / 429 / 401 各码的产出文件必须**等于**清单，多一个少一个都红 | 多 = 绕过统一出口；少 = 清单僵化 |
| R5 | `PayloadTooLarge` / `RateLimited` / `Unauthorized` 三个组件存在且都 `$ref` 到 `ErrorResponse` | — |
| R6 | 自证计数（ADR 0165）：带请求体 ≥ 35、`ApiKeyAuth` ≥ 30、413 ≥ 35、429 ≥ 30、401 ≥ 120、出口文件 ≥ 7 | 解析器退化不许报 OK |

R2 的 `PROTECTED` 前缀与登录端点都**从代码里读**，不在脚本里重抄一份：前缀来自
`ApiPaths.java` 的 `PROTECTED = List.of(...)` 实参（按路径段匹配，`/api/payments-archive` 不算），
登录端点用常量 `LOGIN_PATH`（它是「唯一一个不在前缀表里却会 429 的端点」，这个身份本身就是
ADR 0025 的设计，写在脚本里比再发明一个「豁免表」更诚实）。

R4 的清单是本期最值钱的一段，也是最容易写成误报的一段：第一版按「文件里出现 `413` 或
`PAYLOAD_TOO_LARGE` 常量名」判定，直接报出 4 处假阳性——`StatusMessages` 是
「状态码 → 中文默认文案」的集中兜底类（ADR 0191 引入），它里面全是
`HttpStatus.PAYLOAD_TOO_LARGE.value()` 这类**比较**，一个响应也不产出。判据因此收窄为只认
「真的写出状态」的四种形态：`setStatus(413)` / `setStatus(HttpServletResponse.SC_xxx)` /
`status(HttpStatus.XXX)` / `SC_UNAUTHORIZED`（过滤器的 401 走私有 helper
`writeJson(response, SC_UNAUTHORIZED, body)`，状态码是**实参**而不是 `setStatus` 的字面量）。
另一处假阳性同理：`ApiExceptionHandler` 会在 chunked 请求被截断后由 Jackson 抛
`HttpMessageNotReadableException`、按 `RequestBodyLimitFilter.causedByPayloadTooLarge(ex)` 转 413
——它是真出口（属于统一异常出口），所以进 413 清单，而不是被排除。

### 三、ADR 0191 的 R6 保留为历史守卫

`check_error_responses.py` 的 R6 要求「`ApiKeyAuth` 操作声明 429 / 413」——这个要求**是新脚本判据的
子集**，一期之内不改它，免得同一期里既改契约又改判据，回归信号互相掩盖。ADR 0191 的 R6 从此写成
「历史守卫，判据已被 ADR 0203 取代为超集」；将来若要收敛，删掉它的 413 分支即可，不会漏。

## 取舍

- **不给 `413` 加 `Retry-After` 或长度上限说明头**：413 不是可重试错误，加头只会误导客户端
  「等一会再发同样大的 body」。
- **401 不做反向判定**（「声明 401 的操作必须在鉴权集合里」）：登录端点 `security: []`，
  密码错时也真的 401，反向判据必须为它开豁免，而豁免表一旦存在就会积累（ADR 0196 的教训）。
  正向判定已经覆盖本期真正会漂移的方向：加了鉴权操作却没写 401。
- **不写 JUnit 运行时断言来咬这件事**：契约与代码的映射是编译期静态事实，用脚本比对更快、
  也更容易定位到具体操作；运行时断言只能覆盖被测试实际打到的路径，等于换个地方空真。
- **出口清单不进 yml**：清单是「架构约束」，不是「部署参数」；进配置就等于允许运维把它改成
  任意值，而改完之后没有任何东西还会红。
- **不把「拒绝响应」扩到 4xx 全集**（403 / 409 / 422 等）：它们的出口分布远比这三个码散
  （403 由 Security 的 `AccessDeniedHandler` 与多处 `@PreAuthorize` 分别产生），逐码收敛需要
  先有一次出口普查；本期只收「与鉴权方式无关或被绑错判据」的这三个码。

## 已知限制

- 脚本只做静态比对，运行时是否真的按契约返回这些码靠既有集成测试：
  `ApiKeyIntegrationTest`（缺 Key / 错 Key 401）、`RequestBodyLimitIntegrationTest`（413）、
  `ConsoleLoginAttemptLimitIntegrationTest`（429 + `Retry-After`）。本期不新增测试类，
  因为代码路径一处未改——**本期改的是契约与守卫，不是行为**。
- R2 只认 `PROTECTED` 前缀与登录端点两类出口；将来若给控制台读接口加统一的租户限流，
  需要把那一类端点也纳入 R2 的判据（届时脚本会因「声明了 429 却没有出口」先红，正好是提醒）。
- R4 的形态判定依赖现有写法（`setStatus` / `status(HttpStatus.X)` / `SC_*`）。若有人改用
  `ResponseEntity.status(413)`（数字字面量）或自定义 `HttpStatusCode` 实现，会被漏掉；
  这一层靠「统一出口」的约定守，不靠正则穷举。
- 契约补的 27 个 413 里，控制台写操作在浏览器里几乎不可能触发（请求体上限 1 MiB），
  但接口是开放 HTTP 端点，压测与错误客户端都能打出来。

## 反向验证

十段逐条 mutate 后跑 `check_reject_coverage.py`，必须按段红、基线绿、恢复后绿。

| 段 | mutate | 脚本回声 |
|---|---|---|
| R1a | 删掉 `POST /api/payments` 的 413 | `[FAIL] R1 POST /api/payments 带请求体却没声明 413 …` |
| R1b | 给没有请求体的 `GET /api/console/auth/csrf` 加 413 | `[FAIL] R1 GET /api/console/auth/csrf 声明了 413 却没有请求体 …` |
| R2a | 删掉登录端点的 429 | `[FAIL] R2 POST /api/console/auth/login 是登录端点却没声明 429 …` |
| R2b | 给 `GET /api/console/auth/csrf` 加 429 | `[FAIL] R2 GET /api/console/auth/csrf 声明了 429 却既不在受保护前缀下 …` |
| R2c | 删掉 `RateLimited` 组件的 `Retry-After` 头 | `[FAIL] R2 RateLimited 组件没有声明 Retry-After 头 …` |
| R3 | 删掉 `POST /api/payments` 的 401 | `[FAIL] R3 POST /api/payments 声明了 ApiKeyAuth 却没声明 401 …` |
| R4a | 在 `ConsoleAuthController` 里自己 `setStatus(413)` | `[FAIL] R4 ConsoleAuthController.java 直接产出 413，但 413 只允许由 … 产出` |
| R4b | 从出口清单删掉 `ApiExceptionHandler` 的 413 项 | `[FAIL] R4 ApiExceptionHandler.java 直接产出 413，但 413 只允许由 … 产出` |
| R5 | 把 `PayloadTooLarge` 的 schema 引用改成不带 `message` 的 schema | `[FAIL] R5 components.responses.PayloadTooLarge 不存在或没引用 ErrorResponse` |
| R6 | 把 `MIN_401` 抬到 500 | `[FAIL] R6 401 声明只解析到 134（下限 500）：解析器退化了，不许报 OK` |

R4a 就是本期要收掉的未来风险：只要有人在任何一个控制器里自己写一句状态码，这一处就会
**绕开统一异常出口**——不经过 `StatusMessages` 的兜底文案、不保证 `ErrorResponse` 形状、
契约里也不会有对应的声明，而在此之前 45 个脚本、全量 `./mvnw verify`、CI 四个 job 全绿。
