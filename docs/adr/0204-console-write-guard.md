# ADR 0204：控制台的写入口必须自己有一条门禁，兜底只承载读

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M156
- 相关：ADR 0196（控制台读接口的租户切片与角色门禁必须成对，本 ADR 补它明确不覆盖的写侧）、
  ADR 0158（菜单、路由门禁与后端角色三方一致）、ADR 0195（控制台每个写入口都必须留痕）、
  ADR 0165（校验脚本的空真）

## 背景

`ConsoleSecurityConfig` 的授权表末尾是一条兜底规则：

```java
.requestMatchers("/api/console/**")
.authenticated()
```

它的语义是「控制台下任何没被上一条规则命中的路径，登录就能访问」。对读接口这是合适的默认值
（商户按租户切片，切片由 ADR 0196 的守卫保证）；对**写接口**它是最坏的默认值：新增一个写端点，
作者只要忘了写 matcher，它就自动对**所有登录用户**开放，包括商户——而构建全绿。

实测：控制台 47 个写端点（45 POST + 1 DELETE + 1 PUT）里，**10 个没有自己的门禁、只靠这条兜底**：

| 写端点 | 真实语义 |
|---|---|
| `POST /api/console/auth/logout` | 登出 |
| `POST /api/console/payments/{orderNo}/recover` | 支付悬置单回查（只读渠道） |
| `POST /api/console/plans` | 建套餐（归本商户） |
| `POST /api/console/plans/{planId}/archive` | 归档套餐 |
| `POST /api/console/plans/{planId}/prices` | 追加价目版本 |
| `POST /api/console/plans/{planId}/price-migrations` | 存量订阅迁移到新价目 |
| `POST /api/console/settlements/{batchId}/confirm` | 确认结算批次（「这批数我认了」） |
| `POST /api/console/settlements/monthly/statements` | 生成单份月度对账单 |
| `POST /api/console/settlements/{batchId}/statements` | 生成单批结算快照 |
| `POST /api/console/webhook/deliveries/{deliveryId}/retry` | 重试本商户死信投递 |

这 10 个恰好都**应该**对商户开放（商户自助、越权由用例层按 404 拒绝），所以今天没有一个人抱怨。
但机制本身不分「该开放的」与「不该开放的」：同一个遗忘动作，如果发生在该给平台管理员的写端点上，
结果就是商户能改全平台的钱或者账本——而这正是 ADR 0196 记下的历史事故（出单覆盖的 matcher 被写成
`POST`，从未命中过；整月漂移体检压根没有 matcher，两者长期只靠方法体里的判断兜着）。

三条既有防线都没有覆盖这件事：

- `check_console_tenant_scope.py` 的 docstring 明写「只覆盖 GET」，写侧的切片语义是三种写法混着，
  按同一套规则会大面积误报；
- `check_console_route_guard.py` 管的是前端菜单/路由与后端角色是否一致，看不到「后端有没有这条规则」；
- `check_console_write_audit.py`（ADR 0195）管的是「写入口有没有留痕」，不问「谁能进来」。

还有一个更隐蔽的缺口：`check_console_tenant_scope.py` 的 R3「matcher 必须命中至少一个映射」是拿
**GET 端点**去比对的。也就是说，一条把方法写成 `GET` 的写 matcher 会被它判为「活着」（路径能命中某个
GET），而实际那个写端点仍然落在兜底——ADR 0196 那次事故的方法错位在写侧至今没有守卫。

## 决策

### 一、兜底从 `authenticated()` 收紧到 `denyAll()`，读接口单独一条

```java
// 读：控制台下所有 GET / HEAD 放给登录用户（商户按租户切片，ADR 0196）
.requestMatchers(HttpMethod.GET, "/api/console/**").authenticated()
.requestMatchers(HttpMethod.HEAD, "/api/console/**").authenticated()
// 写：必须自己有一条门禁，没声明的写方法一律拒绝（ADR 0204）
.requestMatchers("/api/console/**").denyAll()
```

这一改把**失败方向翻过来**：以前「漏写 matcher」的后果是「静默对所有人开放」，现在是「403」。
403 是响亮的、前后端都立刻能看到的失败；`accessDeniedHandler` 返回
`{"message":"无权访问"}`，前端拦截器会直接弹错。

`HEAD` 与 `GET` 同档是因为它们都是读语义（Spring 也把 `HEAD` 交给 `GET` handler 处理），
不给它留一条 `denyAll` 的缝隙。

### 二、10 个只靠兜底的写入口补齐显式门禁

按各自真实语义分组声明，注释写明「为什么对商户开放」，让下一个改这个文件的人看到的是**结论**而不是
猜测。四条套餐写入（`plans` 与三个子路径）与结算确认/单份生成/单份快照/Webhook 重试都是商户自助；
`auth/logout` 是会话动作；`payments/*/recover` 只读渠道、绝不再扣一次（与 `charge-attempts/*/recover`
同档，ADR 0116）。

顺带把末尾那条兜底的注释从「新路径会落到 `/api/console/**` 的 `authenticated()`，等于让商户关掉任意
工单」改成与 denyAll 一致的措辞——那条注释解释的是为什么批量处理要单独列，结论没变，理由变了。

### 三、新增第 47 个脚本 `check_console_write_guard.py`，六段

解析器**复用** `check_console_tenant_scope.py` 的 `read_endpoints` / `read_matchers` / `path_matches` /
`gate_of`（`import`，不重写一份）：两侧共用同一套 Java 解析，改一处不会让两个脚本各说各话。

| 段 | 判据 |
|---|---|
| R1 | 每个写端点（`POST` / `PUT` / `PATCH` / `DELETE`）必须命中至少一条**显式** matcher——把 catch-all 从表里剔掉后 `gate_of` 不得落到「无规则」 |
| R2 | 写端点的门禁不得是 `permitAll`；唯一例外 `POST /api/console/auth/login` 必须写在白名单里（僵尸白名单报错），且公开写端点**恰好一条** |
| R3 | catch-all 必须是 `denyAll`，且必须存在 `GET /api/console/**` 与 `HEAD /api/console/**` 的 `authenticated()` 两条——兜底档位被改成 `authenticated()` 或 GET 行被删掉都要红 |
| R4 | 每条带写方法的 matcher 必须命中同方法的真实端点（抓「方法写成 GET」「路径拼错」——这是 ADR 0196 事故在写侧的翻版） |
| R5 | 写端点被多条规则覆盖时，**段数最多的那条（最精确）决定门禁**，最终门禁必须等于它的档位；多条同样精确却档位不同则是歧义，也红 |
| R6 | 自证计数（ADR 0165）：写端点 ≥ 45、显式命中 ≥ 45、写 matcher ≥ 30、`ADMIN` 档 ≥ 15、`AUTH` 档 ≥ 25、matcher 总数 ≥ 50 |

R5 是本期最容易被忽略的一段：12 个写端点（`billing/subscriptions/*/cancel|activate|pause|resume|invoices|
payment-method|plan`、`billing/invoices/*/void`、`billing/charge-attempts/*/recover`、
`api-keys/*/rotate|revoke`）同时被「精确规则」和「宽规则」覆盖，语义完全由**声明顺序**决定。
把 `/api/console/billing/**` 那条 `hasRole(PLATFORM_ADMIN)` 往上挪一行，这 10 个商户自助动作立刻全变
403，而所有脚本照旧全绿——两条规则都「命中」，没有任何一侧会报「不一致」。R5 用「最精确者生效」
把这件事变成可判的：`/api/console/billing/**` 是 2 段、`/api/console/billing/subscriptions/*/cancel`
是 5 段，后者必须决定门禁。顺序一反转，`gate_of` 拿到的最终档位就与最精确规则不符，当场红。

## 取舍

- **不用 `HttpMethod` 枚举穷举来兜底**（例如显式列 `POST` / `PUT` / `PATCH` / `DELETE` 四条 `denyAll`）：
  新增方法类型（将来若引入 `OPTIONS` 处理）会静默漏掉；一条不带方法的 `denyAll` 才是「其余全拒」。
- **不给 `OPTIONS` 放行**：控制台与后端同源，浏览器不发预检；真有跨域需求时应当显式开 CORS 并
  同时声明 `OPTIONS`，而不是靠兜底放行。
- **不把 R5 做成「禁止多档覆盖」**：现有 12 处是刻意的设计（宽规则承载「其余 billing 端点给管理员」），
  强行要求互斥就得把 `/api/console/billing/**` 拆成十几条精确规则，改错的代价是权限反转。也**不做
  「覆盖对」登记表**：登记 12 行会随端点增减而腐烂，而「最精确者生效」是能从配置本身算出来的事实，
  不需要人维护第二份清单。
- **不把守卫做到「谁能写哪些商户」**：那是用例层的 `BillingMerchantScope` / `tenantScope` 的职责，
  已由 ADR 0196 与各写入口的集成测试覆盖。这期只守「门禁在配置里存在且档位正确」。
- **不引入 `@PreAuthorize`**：方法级注解散在 47 个方法上，比集中一份配置更难看出整体分布；
  ADR 0196 的结论「门禁写成配置」继续成立。

## 已知限制

- 脚本只做静态比对；运行时是否真的 403 靠新增的 `ConsoleWriteGuardIntegrationTest` 三例
  （未声明写方法 403、`DELETE` 打在只读路径 403、商户仍可建本商户套餐）。
- R1 只认「显式 matcher」，不判断那条 matcher 的档位是否**业务正确**（例如把商户自助动作误写成
  `PLATFORM_ADMIN`）——那由前端路由守卫（ADR 0158）与各写入口的集成测试咬，两层分工不变。
- R5 把「精确度」定义为路径段数，这是一个启发式：若有两条规则段数相同而 dst 不同（例如
  `/a/*/b` 与 `/a/x/*` 同时命中 `/a/x/b`），脚本按「歧义」报红、交人工判断，而不去实现完整的
  优先级模型（Spring 自己按声明顺序，没有「更具体者优先」的规则）。
- 兜底改 `denyAll` 之后，任何**新的读接口**只要写成非 `GET` 方法（例如用 `POST` 做查询）都会 403；
  如果将来确实需要「POST 查询」，必须显式声明并在此 ADR 追加理由。

## 反向验证

八段逐条 mutate 后跑 `check_console_write_guard.py`，必须按段红、基线绿、恢复后绿。

| 段 | mutate | 脚本回声 |
|---|---|---|
| R1 | 删掉 `POST /api/console/plans` 那条 matcher | `[FAIL] R1 POST /api/console/plans 只靠 /api/console/** 兜底 …` |
| R2 | 把 `POST /api/console/webhook/deliveries/*/retry` 挪进 `permitAll` 那条（白名单外公开写端点） | `[FAIL] R2 … 公开写端点只能有 POST /api/console/auth/login 一条` |
| R3a | 把 catch-all 改回 `authenticated()` | `[FAIL] R3 catch-all 是 authenticated()，写入口漏声明就会静默开放` |
| R3b | 删掉 `GET /api/console/**` 那条 | `[FAIL] R3 缺 GET /api/console/** 的 authenticated()，读接口会 403` |
| R4 | 把 `POST /api/console/payments/*/close` 那条的 `HttpMethod.POST` 改成 `GET` | `[FAIL] R4 GET /api/console/payments/*/close 命中不到同方法的映射 …` |
| R5a | 把 `/api/console/billing/**` 那条 `hasRole` 整组挪到精确规则之前（只对 `billing/invoices/*/void` 生效的顺序反转） | `[FAIL] R5 POST /api/console/billing/invoices/{invoiceId}/void 最终门禁是 ADMIN … 但最精确的规则要求 AUTH` |
| R5b | 给 `billing/invoices/*/void` 再加一条同段数、`hasRole` 的另一写法（歧义） | `[FAIL] R5 … 被多条同样精确的规则覆盖且门禁不同` |
| R6 | 把 `MIN_WRITES` 抬到 500 | `[FAIL] R6 写端点只解析到 47（下限 500）` |

R3a 就是本期要收掉的原状：兜底退回 `authenticated()`、其余不动，`PATCH /api/console/overview` 从 403
变 405（Spring 的「方法不支持」意味着**已经进入控制器匹配**，权限层已放行），而所有脚本全绿。
