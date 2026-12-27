# ADR 0190：契约的鉴权声明必须逐操作显式——继承全局让「删掉一行即裸奔」无人察觉

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M142
- 相关：ADR 0004（API Key 鉴权）、ADR 0158（菜单、路由门禁与后端角色三方一致）、
  ADR 0183（SDK 协议常量）、ADR 0165（校验脚本的空真）

## 背景

`docs/openapi.yaml` 第 19 行有一条全局声明：

```yaml
security:
  - ApiKeyAuth: []
```

它的语义是「本文件里所有操作默认需要 `X-API-Key`」。136 个操作的现状分布：

| 形态 | 条数 | 含义 |
|---|---|---|
| 显式 `security: [{ApiKeyAuth: []}]` | 21 | 开放 API 的订阅、账单、套餐、支付方式 |
| 显式 `security: [{ConsoleSession: []}]` | 102 | 控制台全部业务端点 |
| 显式 `security: []` | 3 | `POST /api/notifications/{provider}`、`POST /api/console/auth/login`、`GET /api/console/auth/csrf` |
| **省略 `security` 键** | **10** | `POST /api/payments`、`GET /api/payments/{orderNo}`、`POST /api/payments/{orderNo}/refunds`、`POST /api/payments/{orderNo}/close`、`POST /api/reconciliation/batches`、`GET /api/reconciliation/batches/{batchId}`、`POST /api/reconciliation/batches/{batchId}/rerun`、`POST /api/reconciliation/tickets/{ticketId}/resolve`、`POST /api/reconciliation/statements`、`POST /api/dev/payments/{orderNo}/pay` |

那 10 个省略键的操作**靠继承全局工作**，而运行时它们确实被保护：`ApiKeyFilter` 的
`PROTECTED_PREFIXES` 是 `/api/payments`、`/api/reconciliation`、`/api/dev`、`/api/subscriptions`、
`/api/invoices`、`/api/payment-methods`、`/api/plans` 七个前缀。也就是说——**现状是对的，但正确性
挂在一行全局声明上，且没有任何东西检查这件事**。

## 静默失效在哪

**一、省略与公开只差两个字符，语义相反。** OpenAPI 里「写 `security: []`」是显式覆盖成「无需鉴权」，
「不写」是继承全局。两者在 YAML 里一处是 `security: []`、一处是没有这一行，评审时几乎不会被注意到，
而后果完全相反：把 `POST /api/payments` 的 `security: []` 多写一行，文档说「公开」、实际 401，接入方
按文档不带头 → 全部失败；把 `POST /api/notifications/{provider}` 的 `security: []` 删掉，文档说
「需要 key」、实际公开（回调本来就必须公开），生成出来的客户端会给 Stripe Webhook 塞 `X-API-Key`，
更糟的是让人以为回调端点受过鉴权保护，而它真正的防线是适配器验签。

**二、删掉第 19 行，10 个操作当场变成公开。** 全局 `security` 是整份契约唯一的「默认值」，任何
重构（拆分契约、按 tag 生成子文件、迁移成 OpenAPI 3.1）删掉或忘了搬这四行，那 10 个端点就从
「需要 key」变成「无需鉴权」，而契约文件本身看起来更干净了、`OpenApiContractTest` 只校验路径与方法、
`mkdocs --strict` 只查链接，全部绿。运行时 `ApiKeyFilter` 仍然保护它们，于是**文档说公开、实际 401**：
契约与实现反了，且反在安全语义上。

**三、反方向：`PROTECTED_PREFIXES` 拼错一个字母，整族端点裸奔而契约照旧说「要 key」。**
把 `/api/plans` 写成 `/api/plan`，`shouldNotFilter` 就对该前缀下 21 个操作一律放行，契约仍然声明
`ApiKeyAuth`，文档看起来完全正常；这个方向比方向二更危险——它让「文档承诺有保护」变成假象。

**四、控制台的 permitAll 是第二处手抄。** `ConsoleSecurityConfig` 里
`requestMatchers("/api/console/auth/login", "/api/console/auth/csrf").permitAll()` 与契约里那两处
`security: []` 是两处独立维护的清单。把 `logout` 也加进 permitAll，契约里 `logout` 仍写着
`ConsoleSession`：文档说要登录、实际不登录也能调，而没人会发现。

## 决策

**一、每个操作必须显式声明 `security`，省略即红。** 全局那四行保留（它是合法的 OpenAPI 用法，
也是当前 10 个操作的语义来源），但守卫不允许任何操作依赖它——改成「显式」之后，删掉第 19 行不再改变
任何端点的语义，脚本也能直接读出每个操作声明了什么，不必先算一次继承。

**二、公开集必须精确等于后端的放行集。** 守卫从两端各读一份事实：

- 契约侧：每个操作解析出 scheme 集合（`ApiKeyAuth` / `ConsoleSession` / 空集）；
- 后端侧：`ApiKeyFilter.PROTECTED_PREFIXES` 的七个字面前缀、`ConsoleSecurityConfig` 的
  `permitAll` 里那三组路径。

判定：

| 路径形态 | 契约必须声明 |
|---|---|
| 命中 `PROTECTED_PREFIXES` 之一 | `ApiKeyAuth` |
| 未命中且不是 `/api/console/**` | `security: []`（当前为 `/api/notifications/**`） |
| `/api/console/**` 且命中 permitAll | `security: []` |
| `/api/console/**` 其余 | `ConsoleSession` |

**三、`PROTECTED_PREFIXES` 的每个前缀必须真被契约里的操作命中。** 拼错的前缀在运行时放行整族端点，
在契约侧看不出任何异常；反过来要求「每个前缀都有操作落在其下」，`/api/plans` 写成 `/api/plan` 时
两侧同时报红——一侧是 21 个操作「不在保护集却声明 key」，一侧是这条前缀没有操作，两句话指向同一处。

**四、新增第 33 个校验脚本 `check_contract_security.py`**，六段判定：

- R1 每个操作必须有 `security` 键（含 `security: []` 这一形态），省略即红；
- R2 命中保护前缀却未声明 `ApiKeyAuth` → 红「契约说公开、运行时 401」；
- R3 未命中保护前缀（非控制台）却声明了 `ApiKeyAuth` → 红「契约说需要 key、运行时裸奔」；
- R4 控制台端点：permitAll 的必须是 `[]`，其余必须恰好是 `ConsoleSession`；
- R5 保护前缀自证：每个前缀至少一个契约操作，且至少一个前缀；
- R6 自证计数：契约侧操作数 ≥ 100、控制台操作数 ≥ 50、保护前缀数 ≥ 5，扫到 0 条不许报 OK。

**五、新增 `ContractSecurityIntegrationTest`，把契约声明与运行时行为对上。** 脚本比对的是
「契约 ↔ 代码里的清单」，还需要一层「清单 ↔ 真实请求」：对 32 个非控制台操作逐个发**不带任何
凭据**的请求，断言契约说受保护的返回 401、契约说公开的不返回 401。这一层能抓住脚本抓不到的漂移——
例如某个 `PROTECTED_PREFIXES` 前缀被删但契约没动，脚本报红；若两者都改错（把 `/api/payments` 从
两端一起删掉），脚本绿而测试红。

## 取舍

**不删掉全局 `security`，也不靠它。** 删掉会让契约在 OpenAPI 语义上「什么都不声明」——生成器会把
20 个操作当作公开的，比现在更坏；保留但禁止依赖，等于把「隐式继承」这条规则从**契约语义**降级成
**文件级冗余**，删不删都不影响任何端点。这一取舍让「改成显式」这一步是纯增量：线上行为一个字节都没变。

**不在契约里表达控制台的角色（`PLATFORM_ADMIN` / 商户用户）。** 那是 `ConsoleSecurityConfig` 的
`hasRole` 与前端 `meta.admin` 的事，ADR 0158 已守三方一致；OpenAPI 的 `security` 只表达「要不要
凭据」，表达能力到 `scope` 为止，把角色塞进去会让契约多出一套与 Spring 不对应的词汇。

**不给 `/actuator/**` 建模。** 它由 `ActuatorSecurityFilter` 与另一把 `X-Actuator-Key` 保护，
不在业务契约里（ADR 0006 已有独立守卫），混进来会让「保护前缀」这张表变成两套鉴权机制的拼盘。

**不给 10 个操作补 `security` 之外的其他改动。** 契约里那 10 处的 `description` 都没有提到鉴权，
补声明即可；顺手改文案会掩盖「这一期只做了声明显式化」这件事。

**不引入生成式契约（从代码生成 openapi.yaml）。** 同 ADR 0188 的取舍：生成会一次性消灭这一类洞，
代价是把前面 20 多期建立的「手抄一致性」守卫全部变成空转，而它们守的正是手抄。

## 已知限制

1. 只判 scheme 集合，不判 scope / role；控制台的角色矩阵仍由 ADR 0158 守。
2. 不判 `X-API-Key` 的**头名**是否与 `ApiKeyFilter.HEADER_NAME` 一致——那是 ADR 0183 的地盘
   （SDK 与后端两侧字面量）。
3. `security: []` 与「缺键」在 YAML 里都合法，R1 只要求键存在、不要求写法统一（`[]` 必须写成
   空数组而不是 `null`，`security:` 后面空着会被 YAML 解析成 `None`，R1 会把它当成「缺键」报红）。
4. 不检查 `securitySchemes` 的定义本身是否与运行时一致（`ApiKeyAuth.in: header / name: X-API-Key`
   与 `ApiKeyFilter.HEADER_NAME`）——同上，归 ADR 0183。
5. 不覆盖 `/actuator/**`、`/api/console/**` 的 CSRF 头（`X-XSRF-TOKEN` 是 header 参数而非
   security scheme）。
6. 运行时测试只对非控制台 32 个操作发请求，控制台端点的 401/403 由既有 `Console*IntegrationTest`
   覆盖；测试断言「非 401」而非具体状态码，因为公开端点的响应取决于请求体。
7. 保护前缀只支持「前缀 + 精确等于」两种命中形态（与 `ApiKeyFilter.shouldNotFilter` 的实现一致），
   不支持通配符；将来 filter 改用 `AntPathMatcher` 时，本脚本要跟着改，否则会假绿。

## 反向验证

八段，各自指向一处、互不重叠（`PYTHONDONTWRITEBYTECODE=1` + `python3 -B`，还原后逐字比对输出）：

| 段 | 突变 | 期望 |
|---|---|---|
| R1 | 删掉 `POST /api/payments` 的 `security` 键 | 红：靠继承全局 |
| R2 | `POST /api/reconciliation/batches` 改成 `security: []` | 红：保护前缀下声明公开 |
| R3 | `POST /api/notifications/{provider}` 改成 `ApiKeyAuth` | 红：非保护前缀却声明 key |
| R4 | `PROTECTED_PREFIXES` 的 `/api/plans` 改成 `/api/plan` | 红：21 个操作「不在保护集却声明 key」+ 前缀无操作 |
| R5 | `ConsoleSecurityConfig` 的 permitAll 加入 `/api/console/auth/logout` | 红：契约说 ConsoleSession、代码说公开 |
| R6 | `GET /api/console/overview` 改成 `ApiKeyAuth` | 红：控制台端点缺 ConsoleSession |
| R7 | 新增 `/api/dev/ping` 操作且不写 `security` | 红：省略键 |
| R8 | 不动任何文件 | 绿（回归） |
