# ADR 0199：Actuator 的对外路径必须由 `management.endpoints.web.base-path` 单一来源派生

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M151
- 相关：ADR 0006（Actuator 保护与 Trivy）、ADR 0029（可观测性与告警）、ADR 0194（CI 必须真跑镜像）、
  ADR 0198（开放 API 路径清单单一来源）、ADR 0143（yml 配置项必须有代码读它）、ADR 0165（校验脚本的空真）

## 背景

`/actuator` 这个前缀在仓库里是**硬编码**的，一共九处，分三类：

| 类 | 位置 | 作用 |
|---|---|---|
| 安全 | `ActuatorSecurityFilter` | 判定「这条请求是不是 Actuator」（health 豁免、其余要运维密钥） |
| 安全 | `ConsoleSecurityConfig` | CSRF 放行、`permitAll("/actuator/health")` |
| 路由 | `SpaFallbackResourceResolver` | `actuator/` 不进 SPA 回退，保持 404 |
| 部署 | `docker-compose.yml` app healthcheck | `curl http://localhost:8080/actuator/health` |
| 部署 | `deploy/observability/prometheus.yml` | `metrics_path: /actuator/prometheus` |
| 部署 | `scripts/smoke.sh` | 等 `/actuator/health` UP |
| 部署 | `scripts/e2e.sh` | 一项 `request GET /actuator/health` |
| 文档 | `docs/operations.md`、`deploy/observability/alerts*.yml` 的描述文案 | 排查指引 |

而 `application.yml` 里**根本没有** `management.endpoints.web.base-path`——靠 Spring 的默认值
`/actuator` 活着，所以今天这九处是对的。

运维要求「别把 Actuator 暴露在 `/actuator`」是很常见的（反代白名单、扫描器噪声）。一旦有人加上
`management.endpoints.web.base-path: /manage` 这一行，九处硬编码同时静默失效，而且**失败方向最糟**：

| 后果 | 机制 |
|---|---|
| 运维密钥保护失效、指标对外裸奔 | `ActuatorSecurityFilter.shouldNotFilter` 判的是 `path.startsWith("/actuator/")`，`/manage/prometheus` 不命中 → 直接放行。`prometheus` 暴露商户维度指标（`yichen.merchants.*`、`yichen.billing.*`） |
| `/manage/prometheus` 返回 `index.html`（200 + HTML） | `SpaFallbackResourceResolver` 只排除 `api/`、`actuator/`，`manage/prometheus` 看起来像前端路由 → 回退 index.html。浏览器里「能打开」，内容是 Vue 首页 |
| 部署卡住 | compose healthcheck 打 `/actuator/health` 得 404，12 次 × 10s 后容器 unhealthy，`smoke.sh` 等不到 UP |
| `ServiceDown` 告警误报 | Prometheus 抓 `/actuator/prometheus` 得 404，`up == 0` |

这四件事在 `./mvnw verify` 里全部隐形：测试类不加载 compose / prometheus / smoke.sh，也没有任何
测试改过 base-path；`check_config_keys`（ADR 0143）只认 `yichen.*` 前缀，`management.*` 不在它视野里；
`check_observability_wiring`（ADR 0148）守的是观测栈**内部**六处引用，不含「栈与应用之间的路径」；
`check_smoke_wiring`（ADR 0194）守 smoke.sh 的结构，不看它等的路径是不是应用真在用的路径。

## 决策

### 1. 唯一来源：配置本身

`application.yml` 显式声明（默认值写在 yml 里，运维可见、可覆盖）：

```yaml
management:
  endpoints:
    web:
      base-path: ${YICHEN_ACTUATOR_BASE_PATH:/actuator}
```

代码侧新增 `app/security/ActuatorPaths`，从同一个键读：

```java
@Component
public class ActuatorPaths {
    ActuatorPaths(@Value("${management.endpoints.web.base-path:/actuator}") String basePath);
    String base();          // 规范化：补前导 /、去尾随 /、空值回落 /actuator
    String health();        // base + "/health"
    boolean isHealth(String path);   // 按路径段匹配，/manage/healthcheck 不命中
    boolean matches(String path);    // base 或 base 之下
    String spaPrefix();     // "manage/"（去前导斜杠），给 SPA 回退判前缀用
}
```

三个 Java 消费者改为引用它，不再出现 `/actuator` 字面量：

- `ActuatorSecurityFilter`：health 豁免与「是不是 Actuator」都走 `ActuatorPaths`。
- `ConsoleSecurityConfig`：`csrfFreePaths()` 里的 Actuator 一项用 `actuatorPaths.base()`；
  `permitAll` 用 `health()` 与 `health() + "/**"`。
- `SpaFallbackResourceResolver` + `ConsoleWebConfig`：构造注入，静态常量只剩 `API_PREFIX = "api/"`，
  Actuator 前缀由 `backendPrefixes()` 动态给出。

### 2. 历史默认前缀永远算后端路径

`SpaFallbackResourceResolver` 的后端前缀集合里，除了当前 `base-path` 派生出的 `manage/`，**仍然
无条件包含 `actuator/`**。这一条不是冗余：base-path 改成 `/manage` 之后，`/actuator/prometheus`
在 Spring 里已经不存在了，但它**必须返回 404，不能变成 200 + `index.html`**。若两条前缀一起消失，
旧地址会被 SPA 回退吃成一张「能打开」的首页——监控、扫描器、人肉排查看到 200 会以为端点还在，
而真正的问题是「它已经不在这儿了」。旧地址的唯一正确表现是 404。

这条是先写测试才发现的：首轮集成测试里 `/actuator/health` 返回的是 200 而不是 404，正是因为
「旧前缀已不是后端路径」，所以它落进了 SPA 回退。

### 3. 非 Java 侧不跟着自动化，但必须被盯着

compose healthcheck、Prometheus `metrics_path`、`smoke.sh`、`e2e.sh` 里的路径**保持字面量**：
它们是部署工件，运行时读不到 Spring 的配置（Prometheus 的 YAML 不会去算应用配置）。改 base-path 时
这四处必须人工同步——所以让脚本在「不同步」时当场报红，而不是让运维在半小时后看到 unhealthy。

## 连带修掉：两个既有脚本被「拼出来的路径」打翻

把 `permitAll("/actuator/health", "/actuator/health/**")` 改成
`permitAll(actuatorPaths.health(), actuatorPaths.health() + "/**")` 之后，`check_console_tenant_scope.py`
（ADR 0196）与 `check_console_route_guard.py`（ADR 0158）**当场全红**，而且红得毫无道理：57 个控制台
GET 里 44 个「门禁是 permitAll」、商户可见页面里的管理员专属调用掉到 0 处。

根因是两张脚本都按「从整段实参里 findall 出所有字符串字面量」来还原 matcher 路径：`actuatorPaths.health() + "/**"`
里那个 `"/**"` 被当成一条完整路径，于是这条 `permitAll` 规则变成「匹配一切」——控制台整张门禁表塌成公开，
管理员专属判定也随之清零。旧写法是纯字面量，所以从没暴露过这个前提。

修法不是给脚本加特例认 `ActuatorPaths`，而是让「还原路径」这件事本身诚实：**只接受整个参数就是一个
字符串字面量**，含 `+` 或方法调用的参数算动态路径，不绑定任何路径、单独计数，并在 OK 行里报出来
（交给 `check_actuator_path.py` 管）。同时 `check_console_route_guard.py` 的规则解析补上先剥离注释——
此前它直接把带中文注释的源码片段按逗号切实参，注释里的逗号会让规则错位（这次被动态路径提前引爆才看见）。

## 取舍

- **不给部署工件做模板化替换。** 用 `envsubst` 把 base-path 注入 prometheus.yml 会让「读一个文件不知道
  它抓哪条路径」，排查成本反而升高；这四处是低频变更的部署常量，一致性用脚本守比用模板守更直白。
- **不把 `ActuatorPaths` 放进 `spring-boot` 的 `ActuatorEndpointProperties`。** 直接 `@Value` 读
  `management.endpoints.web.base-path` 与 Spring 自己的取值来源完全一致（同一个键、同一个默认值），
  中间多一层包装只会多一处可能不同步的地方。
- **`/actuator` 不进 `ApiPaths`（ADR 0198）。** 那是开放 API 的鉴权清单；Actuator 由
  `ActuatorSecurityFilter` 用独立运维密钥保护，语义不同，混在一张表里会让 `check_api_prefix_lists`
  的「受管前缀」边界变模糊。
- **本期不动 `management.server.port`。** 独立管理端口是另一件事（要动 compose 端口、抓取目标、
  smoke 探测），且它不会像 base-path 这样让保护静默失效——端口一变，抓取直接连不上，是「响亮的失败」。

## 已知限制

- 脚本只能保证「四处部署工件与 yml 的默认值一致」；真正把 base-path 改成 `/manage` 时，脚本会红，
  需要人工把这四处一起改（这是有意设计的提醒，不是自动化）。
- `server.servlet.context-path` 是另一个同族风险（一改全部 `/api/**` 与静态资源都偏移），本期不做：
  它影响面覆盖全部端点与前端构建产物，需要单独一期。
- 反向代理重写路径（`/metrics` → `/actuator/prometheus`）不在任何守卫范围：那是网关配置，
  仓库里没有它的单一来源。

## 守卫

新增 `scripts/check_actuator_path.py`（第 42 个校验脚本，进 CI 的 console job——原文误记为
`test` job，M161 按实测修正，见 ADR 0209），六段：

| 段 | 判什么 | 反例 |
|---|---|---|
| R1 单一来源 | `yichen-pay-app/src/main/java` 下除 `ActuatorPaths` 外不得出现 `/actuator` 字面量 | 谁再在过滤器里写 `"/actuator/health"` |
| R2 配置声明 | yml 必须有 `management.endpoints.web.base-path`，且默认值与 `ActuatorPaths` 的 `@Value` 默认值一致 | yml 写成 `/manage` 而代码默认 `/actuator` |
| R3 部署工件一致 | compose healthcheck、prometheus `metrics_path`、`smoke.sh`、`e2e.sh` 里的路径必须等于 `base + /health` 或 `base + /prometheus` | 改了 yml 忘了改 Prometheus |
| R4 抓取端点已暴露 | `metrics_path` 末段必须在 `management.endpoints.web.exposure.include` 里 | exposure 去掉 `prometheus`，抓取 404 |
| R5 消费者引用 | 三个 Java 消费者都必须引用 `ActuatorPaths` | 某个类又从自己的常量里取前缀 |
| R6 自证计数 | 部署工件里解析到的路径点 ≥ 4、消费者 ≥ 3，任一侧退化到 0 不许报 OK | 正则失效后静默全绿（ADR 0165） |

## 反向验证

`/tmp/m151_rev.py` 逐段 mutate 后跑脚本、跑完恢复；基线绿，八段全部按预期红：

| 段 | mutate | 期望 |
|---|---|---|
| 基线 | 不动 | 绿（4 处部署工件 + 3 个消费者全对上） |
| R1a | 在 `ActuatorSecurityFilter` 里写回 `"/actuator/health"` | 红：R1 字面量回流 |
| R1b | 在 `ConsoleSecurityConfig` 里写回 `"/actuator/health"` 与 `"/actuator/health/**"` | 红：R1 字面量回流 |
| R2a | yml 的 base-path 改成 `/manage`（代码默认仍 `/actuator`） | 红：R2 默认值不一致 |
| R2b | 删掉 yml 的 base-path 一行 | 红：R2 没有显式声明 |
| R3a | prometheus `metrics_path` 改回 `/metrics` | 红：R3 与 base 不一致 |
| R3b | compose healthcheck 打 `/actuator/healthz` | 红：R3 路径错 |
| R4 | exposure 去掉 `prometheus` | 红：R4 抓取端点未暴露 |
| R5 | 把 `ActuatorSecurityFilter`、`ConsoleSecurityConfig` 的 `ActuatorPaths` 换成 `ApiPaths` | 红：R5 消费者未引用（同时 R6 计数掉到 1） |

运行时证据（`ActuatorBasePathIntegrationTest`）：把 base-path 设成 `/manage` 起应用，
`/manage/health` 必须 200、`/actuator/health` 必须 404 且**不是 index.html**、`/manage/prometheus`
无密钥必须 401、带运维密钥必须 200 且 `Content-Type` 是 `text/plain`（不被 SPA 回退吃掉）。
