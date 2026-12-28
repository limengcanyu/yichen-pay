# ADR 0196：控制台读接口必须真的按租户切片，且切片与角色门禁必须成对

- 状态：已采纳
- 日期：2026-12-28
- 里程碑：M148
- 相关：ADR 0158（菜单、路由门禁与后端角色三方一致）、ADR 0190（契约鉴权逐操作显式）、
  ADR 0171（审计动作收敛成枚举）、ADR 0193（「商户不存在」唯一出口）、
  ADR 0038（订阅子树的商户级隔离）、ADR 0165（校验脚本的空真）、ADR 0195（上一期）

## 背景

控制台有两道互相独立的防线：

| 防线 | 在哪 | 管什么 | 谁守着 |
|---|---|---|---|
| 角色门禁 | `ConsoleSecurityConfig` 的 `requestMatchers(...)` 链 | 「这个角色能不能进这个路径」 | ADR 0158 守前端菜单/路由/后端角色三方一致；ADR 0190 守**契约**的 `security` 声明 |
| 租户切片 | 控制器方法体里的 `ConsoleSupport.tenantScope(user)` | 「进来的人看到哪些商户的数据」 | **没有任何守卫** |

两道防线的组合才是正确性：路径落在 `authenticated()`（商户用户可访问）时，方法体**必须**按
`tenantScope(user)` 切片；路径落在 `hasRole("PLATFORM_ADMIN")` 时，方法体不需要切片（管理员天然
全平台），此时若还有切片，那段切片就是死代码，而且暗示了「这个端点本该给商户用」。

实测现状是对的：57 个控制台 GET 里 45 个 `authenticated()` 全部切了片，10 个 `hasRole` 全平台
（其中 2 个还做 `requireMerchant` 校验），剩下 2 个是 `/auth/me` 与 `/auth/csrf`（会话端点，
按定义没有商户维度）。**但这份正确性完全靠人记着**，下面三个方向都能在构建全绿的前提下把防线拆掉：

**一、新增一个读接口忘了切片。** 控制器里加一个 `@GetMapping`，路径落在 `/api/console/**` 的
`authenticated()`，方法体里忘了 `tenantScope(user)`——商户用户登进控制台，看到的是全平台的数据。
`OpenApiContractTest` 只比路径与方法；契约不描述租户切片；控制台的集成测试大多用管理员账号（管理员
`tenantScope` 返回 `null`，切片与否结果一样），于是这个漏洞一个红灯都不会触发。

**二、把一个按商户切的读接口挪进管理员门禁。** 把某个 GET 加进 `hasRole("PLATFORM_ADMIN")` 的
matcher 列表：商户用户当场 403（功能回归），而方法体里的 `tenantScope(user)` 变成永远返回 `null`
的死代码。前端菜单、路由（ADR 0158）全绿——它们只关心「这个页面给不给商户看」，不关心端点是谁的。

**三、matcher 路径拼错。** `/api/console/billing/charge-attempts` 少写一个 `s`，这条 matcher 不再
命中任何端点，端点静默落到 `/api/console/**` 的 `authenticated()`——管理员端点对商户开放（或者反过来
全站 403 而单测全绿，因为单测用的是 `MockMvc` 直连控制器、绕过安全链）。

## 决策

**一、新增第 39 个校验脚本 `scripts/check_console_tenant_scope.py`，六段判定（只覆盖 GET）。**

- **R1 切片覆盖**：每个控制台 GET 的方法体里必须出现 `tenantScope(` 或 `requireMerchant(`；
  两者都没有时，路径必须落在 `hasRole("PLATFORM_ADMIN")` 门禁下（管理员天然全平台），
  或进 R4 白名单。落到 `authenticated()` 又没切片的读接口直接红。
- **R2 门禁成对**：方法体出现 `tenantScope(` 的 GET **不得**被管理员门禁覆盖。这一条是 R1 的反面：
  切片说明「这个端点按商户看数据」，管理员门禁说明「这个端点只给管理员」，两者同时成立意味着要么
  商户被误拒（功能回归），要么切片已经是死代码。实测现状 0 例，但它是**以后必然会出现**的错误形态
  （复制一个带切片的 GET 到管理员区）。
- **R3 matcher 必须命中映射**：`ConsoleSecurityConfig` 里每条 `/api/console/` 开头的 matcher 路径，
  必须至少命中一个控制器的「方法 + 路径」；命不中就是拼错了，那个端点实际落到 catch-all。
- **R4 白名单**：`/api/console/auth/me`、`/api/console/auth/csrf` 两条明文写理由（会话端点没有商户
  维度），且必须真的命中；僵尸白名单报错。
- **R5 切片结果必须被消费**：`String scope = ConsoleSupport.tenantScope(user);` 这样的局部变量，
  必须在同一方法体里再被引用一次以上。切片了却把 `scope` 扔掉、查询照样全平台，是最难看出来的一种
  （代码里有 `tenantScope` 五个字，R1 也判绿）。
- **R6 自证计数**（ADR 0165）：GET ≥ 50、`authenticated()` 档 ≥ 40、管理员档 ≥ 8、matcher 命中 ≥ 20；
  任何一侧为 0 不许报 OK（解析器退化成「一条都没匹配上」时宁可红）。

**二、新增 `ConsoleTenantScopeIntegrationTest` 四例，把「静态切片」变成「运行时事实」。**

静态守卫只能证明「代码里有 `tenantScope`」，证明不了「商户真的看不到别家的」。四例覆盖：

| 用例 | 断言 |
|---|---|
| 商户用户列表只返回本商户 | 商户 A 的订阅列表里只有 A 的，B 的不出现 |
| 商户用户传别家 `merchantId` 参数不能放宽 | `?merchantId=MRC-B` 仍只返回 A 的；账单列表传别家返回空 |
| 管理员端点对商户用户是 403 | `GET /api/console/merchants`（管理员档）商户访问 403 |
| 管理员看得到全平台 | 同一列表管理员能看到 A 与 B 两行 |

第三例是 R1/R2 的运行时对应物：静态上「未切片 + 管理员门禁」是允许的组合，运行时必须真的是 403，
否则「管理员档」只是注释。

**三、不改任何生产代码。** 这一期是把已经正确的事钉成事实：现状 45/10/2 的组合是对的，但正确性此前
没有任何东西检查。与 ADR 0158 / 0190 同型——它们也不改行为，只把「两处本该一致的事实」变成可校验。

## 取舍

- **只覆盖 GET。** 写入口的租户语义是三种混着的：`tenantScope(user)` 当 scope 实参传进用例层
  （管理员传 `null` 表示不限商户）、`requireMerchant` 校验被引用对象存在、以及私有归属校验
  （`requireKeyOwner` 一类）。同一套「必须切片」规则套上去会大面积误报，而且写入口的「有没有留痕」
  已经由 ADR 0195 的第 38 个脚本守着。写入口的越权靠各自用例层的 `xxxScope` 与既有集成测试。
- **不把 R2 用到写入口。** 结算的 5 个写入口是「管理员门禁 + `tenantScope` 当 scope 实参」，那是
  合法的纵深防御写法（今天管理员传 `null`，将来若开放给商户就自动正确），不是矛盾。
- **不要求每个 GET 都显式声明租户维度**（例如在注解上标 `@TenantScoped`）。注解会让切片变成「声明」
  而不是「调用」，`tenantScope(user)` 的实际返回值仍可能被丢掉；而且改 45 个方法签名，收益只是把
  R1 的正则换成另一个正则。
- **不校验 `tenantScope` 的返回值真的进了 SQL 的 WHERE**。那需要追进仓储层，属于「切片是否生效」的
  另一半，用运行时集成测试（上面四例）覆盖比静态追更可靠。

## 已知限制

- R1 判的是「方法体里出现 `tenantScope(` 或 `requireMerchant(`」，判不了「这个切片作用在了正确的查询
  上」（例如把 `scope` 传给了无关参数）。运行时由 `ConsoleTenantScopeIntegrationTest` 与各功能的
  越权用例覆盖。
- R5 只判局部变量被再次引用，判不了「引用是无效引用」（例如 `log.debug(scope)`）。
- 走 `HttpMethod.POST` 的读语义端点（例如将来加一个 `POST /search`）不在 R1 的覆盖范围内，需要
  扩展脚本时把方法集合放宽。
- 安全配置里非 `/api/console/` 的 matcher（`/actuator/**`、`/api/notifications/**`）不在 R3 的范围内。

## 反向验证

`/tmp/m148_rev.py` 逐段 mutate 后跑脚本，跑完恢复；七段全部按预期红，基线绿：

| 段 | mutate | 期望 |
|---|---|---|
| 基线 | 不动 | 绿（57 个 GET / 45 切片 / 10 管理员档 / 2 白名单） |
| R1 | 把 `listSubscriptions` 的 `String scope = ConsoleSupport.tenantScope(user);` 换成 `String scope = null;` | 红：`R1 … listSubscriptions 是读入口却没有租户切片` |
| R2 | 把 `/api/console/billing/subscriptions` 的 matcher 从 `authenticated()` 挪进管理员档 | 红：`R2 … 已切片却被管理员门禁覆盖` |
| R3 | matcher 里把 `charge-attempts` 写成 `charge-attempt` | 红：`R3 matcher … 命中不到任何控制器映射` |
| R4 | 白名单塞一条不存在的入口 + 一条空理由 | 红：命中不到 / 没有写明理由 |
| R5 | 取到 `scope` 后改成用 `null` 查库（`scope` 只赋值不引用） | 红：`R5 … scope 取了却没用` |
| R6 | 把 `MIN_GETS` 抬到 500 | 红：`R6 只解析到 57 个 GET（下限 500）` |

另有一层运行时证据：把 `listSubscriptions` 的切片改成 `null`（等价于「商户看全平台」），
`ConsoleTenantScopeIntegrationTest` 的第一例会红——静态守卫与运行时断言分别覆盖「有没有写」与
「写了是否生效」。
