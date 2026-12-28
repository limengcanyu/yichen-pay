# ADR 0195：控制台每个写入口都必须留痕

- 状态：已采纳
- 日期：2026-12-28
- 里程碑：M147
- 相关：ADR 0162（审计动作名三方一致）、ADR 0171（动作收敛成枚举、动作↔资源配对）、
  ADR 0172（审计落库失败可见化与列宽守卫）、ADR 0173（审计动作的引用侧纳入守卫）、
  ADR 0165（校验脚本的空真）、ADR 0190（契约鉴权逐操作显式）

## 背景

`audit_log` 是这套系统里唯一「事后追责」的凭据，而它只记录「代码里主动写了审计」的动作。
M114 / M123 / M125 已经把「已登记的动作用得对不对」守成了事实：动作名在后端枚举、前端标签表、
契约 enum 三处一致，枚举里没有死动作，一个动作只对应一个资源，SQL 与契约查询参数里的字面量
也能追到枚举。

**但这套守卫只问「用得对不对」，从不问「登记了没有」。** 实测控制台 47 个写映射
（`@Post/Put/Patch/DeleteMapping`），有 4 个方法体里一个 `AuditAction.*` 都没有：

| 入口 | 方法 | 现在的行为 |
|---|---|---|
| `POST /api/console/merchants` | `createMerchant` | 校验列宽 → `insertMerchant` → 返回 201 |
| `POST /api/console/users` | `createUser` | 校验列宽 → 密码 `encode` → `insertUser` → 返回 201 |
| `POST /api/console/auth/login` | `login` | `authenticate` → `changeSessionId` → `saveContext` → 返回用户 |
| `POST /api/console/auth/logout` | `logout` | `clearContext` + `session.invalidate` |

`docs/openapi.yaml` 里这四条 `action` 字段的 enum 是「那 42 个审计动作」，前端 `ACTION_OPTIONS`
也是同一份 42 项——两处都正确，因为它们描述的是**已登记**的动作集合，而这四条入口不在里面。

## 静默失效在哪

**一、账号生命周期是最敏感的入口，恰恰没有痕迹。** 建商户意味着「此后该商户的一切流水都挂在
这个 id 名下」；建用户意味着「多一个人能登进控制台」。这两个动作都不写审计，事后要回答
「`MRC-xxx` 是谁建的」「`USR-yyy` 是谁开的」只能靠翻应用日志，而日志有滚动与保留期。

**二、登录/登出完全静默。** 现在的证据链只有一端：M24 的 `ConsoleLoginAttemptLimiter` 统计
**失败**次数、M124 让审计**落库失败**可被告警盯住。成功的登录一条记录都没有——账号被借用时
没有任何线索；也无法判断一次会话是自然过期还是有人主动登出。这恰好是审计最典型的用途。

**三、这个洞不会自己暴露。** 审计页筛「新建商户」只有空结果，看的人会得出「这段时间没人建过」
——和 ADR 0162 里「前端有、后端没有 → 死选项」是同一个静默失效，只是这次连动作名都没登记，
连标签表与契约都对不上，三方一致守卫反而一句话都不会说。

**四、新增写入口最自然的写法就是不写审计。** 47 个里已有 4 个先例，复制一个控制器方法时
不带 `auditRecorder.record(...)` 是最省事的写法，构建全绿、测试全绿、审计页静默少一条。

## 决策

**一、补 4 个动作，全部走枚举（46 个动作）。** `AuditAction` 新增 `MERCHANT_CREATE`、
`CONSOLE_USER_CREATE`、`CONSOLE_LOGIN`、`CONSOLE_LOGOUT`，各带一行 javadoc 说明它守的是什么，
四个方法体里各写一条 `auditRecorder.record(...)`：

| 动作 | targetType | targetId | merchantId | detail |
|---|---|---|---|---|
| `MERCHANT_CREATE` | `MERCHANT` | 新商户 id | 新商户 id（自己） | `code=…, name=…` |
| `CONSOLE_USER_CREATE` | `CONSOLE_USER` | 新用户 id | 所属商户 | `username=…, role=MERCHANT_USER` |
| `CONSOLE_LOGIN` | `CONSOLE_USER` | 登录者 id | 登录者商户 | `ip=…` |
| `CONSOLE_LOGOUT` | `CONSOLE_USER` | 退出者 id | 退出者商户 | `ip=…` |

**二、登出必须在 `clearContext()` 之前取 `Authentication`。** 清完上下文就再也拿不到「是谁退出的」；
`session.invalidate()` 之后请求对象仍然可用，所以记录放在最后写。未登录的登出是幂等 no-op，
不写一条 actor 为空的审计（那等于制造假记录）。

**三、建用户的 detail 只写用户名与角色，密码绝不进审计。** 审计表是长期保留的（默认 180 天），
把明文密码写进去比不写审计更糟。

**四、登录的来源只取 `request.getRemoteAddr()`，不解析 `X-Forwarded-For`。** 后者在无可信代理
配置时可以被任意客户端伪造，写进审计等于给追责链掺假；真实客户端 IP 需要反向代理侧的协议约定，
属于另一期。

**五、三方一致同步，一个都不许漏。** `AuditAction` 46 个常量、`AuditLogView.vue` 的
`ACTION_OPTIONS` 46 项（`新建商户` / `新建用户` / `登录` / `登出`）、契约三处 enum
（`AuditLogRow.action`、`GET /api/console/audit-logs` 的 `action` 查询参数、
`ReconTicketTimelineEntry.action`）与描述里的「42 个审计动作」一并改成 46。
`check_audit_actions.py` 会立刻验这三处是不是真的相等。

**六、新增第 38 个校验脚本 `scripts/check_console_write_audit.py`，六段判定：**

- R1 覆盖：控制台目录下每个写映射的方法体里必须出现 `auditRecorder.record(`；
- R2 形状：`record` 的第 2 个实参必须是 `AuditAction.<CONST>`，退回裸字符串同样报红
  （裸串拼错编译通过，`check_audit_actions.py` 认不出来，等于绕开 ADR 0171）；
- R3 单条：一个方法只许记一条审计——多条会让「动作 ↔ 单一资源」的配对失去可校验性，
  确需多条时进豁免表并写明理由；
- R4 豁免表：默认必须为空；每条要写理由，且必须真的命中一个写入口（命不中同样报错，
  防止豁免表变成永久藏污纳垢的地方）；
- R5 自证计数（ADR 0165）：写映射数必须 ≥ 40，且覆盖数必须等于「写入口数 − 豁免数」，
  扫描退化成一条都没匹配上时宁可红；
- R6 交叉：`record` 引用的每个动作都必须真的声明在 `AuditAction` 里——缺一个就是「记了一个
  标签表和契约都不认识的动作」，审计页会印原始串、下拉里也筛不出来。

**七、新增 `ConsoleWriteAuditIntegrationTest` 五例**：建商户写一条 `MERCHANT_CREATE` 且资源是
新商户自己、建用户的 detail 不含明文密码、登录的 actor 是登录者本人、主动登出写一条
`CONSOLE_LOGOUT`、没有会话的登出被拒且不留一条没有 actor 的审计。同时把 `AuditActionTest`
的「动作总数」断言从 42 改成 46，并加一例显式断言这四个动作都在枚举里——它是这套动作集合的
唯一单元测试，改数字是刻意的动作，删掉某个入口的审计时不至于一路静默。

## 取舍

- **不记登录失败。** 失败时没有可信的 actor（用户名可能是编的），记一条 actor 为空、targetId
  为空的审计只是把 `ConsoleLoginAttemptLimiter` 的计数换个表存，而且会让「审计里出现一条
  谁都没做过的事」。失败路径已有计数、指标与 WARN 日志，另开一期再接。
- **不给 GET 记审计。** 本期收口的是「写入口」；导出类 GET（月度对账单 CSV 等）的留痕已有
  对应动作，但它属于「读取也要留痕」的另一条线，混进来会让「47 个写映射全覆盖」这个判据失去
  清晰边界。
- **不用 AOP / 拦截器自动织入审计。** 自动织入只能记「调了什么路径」，记不到业务动作名、
  业务资源 id 与商户归属；而且一旦织入，第 38 个脚本按方法体核对的判据就没了（拦截器替所有
  方法「代填」），守卫会退化成形式检查。显式调用点才是能被脚本反证的东西。
- **不在守卫里判「动作 ↔ HTTP 方法」的绑定**（例如 `MERCHANT_CREATE` 只许 POST）。动作语义
  已经由 javadoc 与资源配对约束，方法级绑定收益低、误报高。
- **不把审计做成「写库失败回滚主流程」。** 保持 ADR 0172 的取舍：动作已成功时审计失败只记
  `yichen.audit.write_failed` 并告警，不反向失败——登录不能因为审计表满而登不进去。

## 已知限制

- 登录审计不含失败尝试（见取舍），失败次数仍只有 limiter 的计数与指标。
- 审计 detail 不含请求体原文（避免密码与 PII 落库），因此「改了什么」只能靠 detail 里点名
  的少数字段推断。
- `ip=` 取的是 `getRemoteAddr()`，反向代理后是网关地址；要记真实客户端 IP 需先约定可信代理头，
  另开一期。
- R1 判的是「方法体里有 `record` 调用」，判不了「这条记录被 `if` 挡住而运行时不会执行」；
  静态可读性就到这一步，运行时证据由集成测试补。

## 反向验证

`/tmp/m147_rev.py` 逐段 mutate 后跑脚本，跑完恢复；七段全部按预期红，基线绿：

| 段 | mutate | 期望 |
|---|---|---|
| 基线 | 不动 | 绿（47 写映射 / 47 有审计 / 0 豁免） |
| R1 | 删掉 `createMerchant` 的 `record` 三行 | 红：`R1 ConsoleMerchantController.java#createMerchant` |
| R2 | 把 `CONSOLE_LOGIN` 写成裸字符串 `"CONSOLE_LOGIN"` | 红：`R2 ConsoleAuthController.java#login` |
| R3 | 在 `logout` 里再插一条 `record` | 红：`R3 ConsoleAuthController.java#logout` |
| R4 | 豁免表塞一条不存在的入口 + 一条空理由 | 红：`R4 … 命不中` 与 `没有写明理由` |
| R5 | `MIN_WRITES` 抬到 400 | 红：`R5 只解析到 47 个写入口（下限 400）` |
| R6 | 把引用改成 `AuditAction.CONSOLE_LOGOUT_TYPO` | 红：`R6 调用了 AuditAction.CONSOLE_LOGOUT_TYPO` |

另有一层不靠脚本的证据：把 `requireWithin` 之外的建用户密码塞进 detail，`ConsoleWriteAuditIntegrationTest`
的 `detail 不含明文密码` 一例会红——脚本守覆盖，测试守内容。
