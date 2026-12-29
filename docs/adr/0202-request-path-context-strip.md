# ADR 0202：自研过滤器的请求路径口径必须与 Spring Security 同一域（剥掉 context-path）

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M154
- 相关：ADR 0198（开放 API 路径清单单一来源）、ADR 0199（Actuator 对外路径单一来源，
  文末「`server.servlet.context-path` 是另一个同族风险，另开一期」）、ADR 0145（compose 变量三方一致）、
  ADR 0165（校验脚本空真）

## 背景

仓库里判「这条请求是不是开放 API / 是不是 Actuator」的代码全在自研过滤器里，而且都用
`HttpServletRequest#getRequestURI()`：

| 位置 | 用途 | 判不中的后果 |
|---|---|---|
| `ApiKeyFilter.shouldNotFilter` | 要不要验 API Key | `shouldNotFilter` 返回 `true` → **整个鉴权跳过** |
| `ApiKeyFilter.doFilterInternal` | 商户密钥能不能访问这条路径 | 商户密钥越权访问对账/调试 |
| `RateLimitFilter.shouldNotFilter` | 要不要按 IP 限流 | 限流器不计数 |
| `MerchantRateLimitFilter.shouldNotFilter` | 要不要计入商户配额 | 商户配额不计数 |
| `ActuatorSecurityFilter.shouldNotFilter` | 要不要验运维密钥 | **运维密钥保护跳过** |

`getRequestURI()` 返回的是**含 context-path** 的完整路径（Servlet 规范 3.0 §9.1：requestURI =
contextPath + servletPath + pathInfo）。而 Spring Security 的 `requestMatchers("/api/console/**")`
匹配的是 servletPath 域（不含 context-path）。**同一件事，两个口径。**

今天没暴露，是因为 `application.yml` 里从来没写过 `server.servlet.context-path`，它恒为空，
两个口径恰好同值。这个键在仓库里一处都没有：`grep -rn "context-path" --include=*.yml --include=*.java`
返回 0 条（`docs/adr/index.md` 与本 ADR 之前的那条「另开一期」除外）。

把这些守卫之外的东西摆在一起看，失败方向是最糟的：

- `ConsoleSecurityConfig` 最后一条是 `anyRequest().permitAll()`——开放 API（`/api/**`）本来就
  **不在 Security 的管辖里**，全靠 `ApiKeyFilter`。过滤器一跳过，开放 API 直接裸奔。
- Actuator 的 `permitAll` 只放健康检查，`/actuator/**` 其余端点全靠 `ActuatorSecurityFilter`。
  它一跳过，含商户维度指标的 `/actuator/prometheus` 对外可读。
- 健康检查在容器里由 compose healthcheck 打、Prometheus 由 `metrics_path` 抓，两者都写的是
  **不带前缀**的绝对路径。context-path 一非空，它们打 404（这两个是响亮的失败），
  但代码侧的四个守卫是**静默**的。

实测（`ContextPathScopeIntegrationTest`，真实容器 + `server.servlet.context-path=/pay`）：

只把 `ApiKeyFilter.shouldNotFilter` 那一行改回 `getRequestURI()`：

```
apiKeyGuardSurvivesContextPath        expected: <401> but was: <404>
actuatorGuardSurvivesContextPath      expected: <401> but was: <200>
```

两个都很难被发现：`/pay/api/payments/PO-CONTEXT-1` 的 **404** 看起来就是「这单不存在」——调用方
不会想到「鉴权压根没跑」；`/pay/actuator/prometheus` 的 **200** 更是把含商户维度指标的端点直接交给
了任何能打到端口的人。而同一轮里另外三条是「绿」的——`/pay/api/notifications` 不是 401、
`/pay/actuator/health` 200、带运维密钥读指标 200。它们绿得没有意义：过滤器整个被跳过，
等于**什么都没判**。这正是「空真」在运行时版本（ADR 0165 讲的是脚本版本）。

## 决策

### 1. 新增 `RequestPaths` 作为唯一剥离点

```java
public static String path(HttpServletRequest request)
```

返回「相对 context-path 的路径」：`getRequestURI()` 去掉 `getContextPath()` 前缀，并规范化
（去重复斜杠、去尾部斜杠、空 → `/`）。四个过滤器的全部路径判定都改走它，
`ApiPaths` / `ActuatorPaths` 的入参只剩这一种来源。

不直接用 `getServletPath()`：它的返回值依赖容器如何映射 `DispatcherServlet`（Spring Boot 把它
注册在 `/`）。在 `/` 精确映射下多数容器返回 context 之后的完整路径，但这是**容器行为**而不是
规范保证的稳定值，一旦换成别的映射方式（`spring.mvc.servlet.path`）就会变成前缀匹配的结果。
自己剥 `contextPath` 是 Servlet 规范写死的关系，行为确定。

### 2. `application.yml` 显式声明这个键

```yaml
server:
  servlet:
    context-path: ${YICHEN_CONTEXT_PATH:}
```

默认空——**本期不改变任何运行时行为**，改变的是「这个键存在且被看见」。在此之前它连一行都没有，
运维要挂前缀只能自己新增，而没有任何东西会告诉他「挂上去会让四个守卫失效」。

### 3. 守卫：`check_context_path.py`（第 45 个脚本）六段

| 段 | 判什么 | 反例 |
|---|---|---|
| R1 口径单一 | `app/src/main` 里不得用 `getRequestURI()` 判路径，必须 `RequestPaths.path(request)` | 新写的过滤器照抄旧代码 |
| R2 键声明 | yml 必须显式声明 `server.servlet.context-path`，且 `RequestPaths` 的 `@Value` 默认值与之一致（同为空） | 删掉那一行，回到「靠默认值活着」 |
| R3 部署工件 | compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、`e2e.sh` 的 Actuator 路径必须等于 `context-path + base-path + /health` 或 `/prometheus` | 挂前缀后容器 unhealthy、抓取 404 |
| R4 剥离点唯一 | 全仓 `getContextPath()` 只允许出现在 `RequestPaths` 内 | 第二个地方自己写一遍剥离，两处规范化规则不同 |
| R5 健康检查豁免同源 | `ActuatorSecurityFilter` 的 `isHealth(...)` 实参必须是 `RequestPaths.path(...)` | 只改了 `matches` 忘了 `isHealth`，健康检查被打 401 |
| R6 自证计数 | 过滤器 ≥ 4、`RequestPaths.path(` 调用 ≥ 4、`getRequestURI()` 残留 0 | 正则失效后空真全绿（ADR 0165） |

R3 与 ADR 0199 的 R3 是同一格局：部署工件**保持字面量**（yaml 与 shell 读不到 Spring 配置），
由脚本守「与 yml 默认值一致」。真挂前缀时需人工同步这四处，这条是有意设计，写进已知限制。

### 4. 运行时证据

`ContextPathScopeIntegrationTest` 五例，把 context-path 真设成 `/pay`：开放 API 无 Key 401、
公共前缀不误伤、`/pay/actuator/prometheus` 无密钥 401、`/pay/actuator/health` 200、带密钥读指标 200。
改前前两条是 200（红），改后全绿；后三条在改前是「假绿」（过滤器整个跳过），改后才是真判。

## 取舍

- **不做「context-path 非空就拒绝启动」**。理由与 ADR 0199 一致：跨出代码边界的外部坐标
  （compose healthcheck、Prometheus `metrics_path`、SDK 的 baseUrl、控制台前端 baseURL）不可能由
  一个 `@Value` 自动派生，一律拒绝启动只会挡住「有反代、真想挂前缀」的部署。这里的选择是
  **让代码侧在任何前缀下都正确**，部署工件靠脚本守默认值一致 + 人工同步。
- **不在 `ActuatorPaths` 里拼 context-path**。`ActuatorPaths` 管的是 `base-path`，`RequestPaths`
  管的是「请求从哪来」，两者正交；拼在一起后 `matches` 的入参就有两种形态，下一次调用的人无法
  从签名判断该传哪一种。
- **不改 Spring Security 的 matcher**。它本来就是对的域（servletPath）。本期统一的是自研过滤器，
  顺手改 Security 才是制造第二个口径。
- **不引入 `server.servlet.context-path` 相关的开关**。这个键只有「空」和「非空」两种，加一个
  「允许非空」的开关等于把已经正确的代码侧再关掉。

## 已知限制

- R3 只能保证「yml 默认值非空时部署四处会红」，运维在运行时用环境变量挂前缀仍要人工同步四处
  （compose healthcheck / Prometheus / `smoke.sh` / `e2e.sh`），脚本看不到运行时。
- SDK 使用者的 `baseUrl` 与控制台前端的 `baseURL` 不在任何守卫范围：它们是调用方的坐标。
- 反代重写路径（`/pay` 在网关摘掉）不在判据里：那种部署下应用看到的 context-path 仍是空，
  本期的修复对它是透明的。
- `spring.mvc.servlet.path`（DispatcherServlet 自己的前缀）是第三种坐标，本期不处理。

## 反向验证

八段逐条 mutate 后跑 `check_context_path.py`，必须按段红、基线绿、恢复后绿。

| 段 | mutate | 脚本回声 |
|---|---|---|
| R1a | `ApiKeyFilter` 的 `shouldNotFilter` 改回 `request.getRequestURI()` | `[FAIL] R1 … 用 getRequestURI() 判路径：context-path 非空时前缀判不中，守卫整个跳过` |
| R1b | `RateLimitFilter` 改回 `getRequestURI()` | 同上（另一处） |
| R2a | 删掉 yml 的 `context-path` 声明 | `[FAIL] R2 application.yml 没有声明 server.servlet.context-path` |
| R2b | `RequestPaths` 的默认值改成 `/pay`（与 yml 空不一致） | `[FAIL] R2 RequestPaths 的默认值 … 与 yml 默认值 … 不一致` |
| R3 | compose healthcheck 的路径改成 `/pay/actuator/health` | `[FAIL] R3 compose healthcheck 的路径 … 与 context-path + base-path 派生值 … 不一致` |
| R4 | 在 `RateLimitFilter` 里自己写一遍 `getContextPath()` 剥离 | `[FAIL] R4 getContextPath() 只允许出现在 RequestPaths` |
| R5 | `ActuatorSecurityFilter` 的 `isHealth` 实参改回 `request.getRequestURI()` | `[FAIL] R5 … isHealth 的实参不是 RequestPaths.path(...)` |
| R6 | 脚本里 `MIN_FILTERS` 抬到 50 | `[FAIL] R6 只解析到 4 个过滤器（下限 50）：正则没咬住` |

R1a 就是本期要收掉的原状：`ApiKeyFilter` 只改这一行，`/pay/api/payments` 立刻从 401 变 404
（鉴权跳过、请求照常进控制器查库），`/pay/actuator/prometheus` 从 401 变 200（完全裸奔），
而其余 44 个脚本、全量 `./mvnw verify`、CI 四个 job 全绿。
