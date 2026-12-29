# 0205 控制台的写入口必须按登录商户收口，归属判定只有一处

- 状态：已采纳
- 日期：2026-12-29
- 里程碑：M157

## 背景

控制台有三道互不相干的防线：

| 防线 | 问题 | 守卫 |
|---|---|---|
| 角色门禁 | 谁能进这个路径 | ADR 0204 `check_console_write_guard.py` |
| 租户切片（读） | 进来的人看到哪些商户的数据 | ADR 0196 `check_console_tenant_scope.py` |
| 写入口留痕 | 动手之后有没有记录 | ADR 0195 `check_console_write_audit.py` |

中间缺一格：**写入口进来之后，改的是不是自己商户的数据**。ADR 0196 的 docstring 明写「只覆盖 GET」，
它的理由是「写入口的租户语义有三种混着，同一套规则会大面积误报」——但这条理由只解释了「不沿用读侧规则」，
没有回答「那写侧由谁守」。ADR 0204 补的是「谁能进」，不是「进来后能动谁的」。于是写侧越权到今天没有任何静态检查。

## 现状盘点

47 个写端点按门禁分档：`AUTH` 27（26 个需要归属校验 + `auth/logout`）、`ADMIN` 19、公开 1。

26 个 `AUTH` 档写入口的归属形态：

| 形态 | 数量 | 端点举例 |
|---|---|---|
| `ConsoleSupport.tenantScope(user)` 内联或赋给 `scope` 后传给用例层 | 24 | 订阅 cancel/activate/pause/resume/invoices/plan、账单 void、支付 close/recover/manual-review、退款 replay、套餐四件、结算确认/单份出单/单批快照、Webhook 死信重试 |
| `ConsoleMerchantController` 私有的 `requireKeyOwner(user, existing.merchantId(), keyId)` | 2 | `POST /api/console/api-keys/{keyId}/rotate`、`POST /api/console/api-keys/{keyId}/revoke` |

`requireKeyOwner` 是 `tenantScope` 的重复实现：

```java
// ConsoleMerchantController 第 262 行
private static void requireKeyOwner(ConsoleUser user, String keyMerchantId, String keyId) {
    if (user.platformAdmin()) {
        return;
    }
    if (user.merchantId() == null || !user.merchantId().equals(keyMerchantId)) {
        throw new NoSuchElementException("API Key 不存在: " + keyId);
    }
}
```

`ConsoleSupport.tenantScope` 的语义是同一件事（管理员 → `null` 即无限制，商户 → 自己的商户号），
所以这是第三份手写归属判定。ADR 0193 已经因为同类原因把两份私有 `requireMerchant` 与五处内联
`merchantExists` 收敛进 `ConsoleSupport`，这是同一个病没治完的那一半。

两处还有一个语义分叉：**同一账号问题得到两种答案**。

| 场景 | 走 `tenantScope` | 走 `requireKeyOwner` |
|---|---|---|
| 非管理员账号没有绑定商户，去取消订阅 | 403「账号未绑定商户」 | — |
| 同一账号去轮换密钥 | — | 404「API Key 不存在」 |

后者把「账号没绑商户」伪装成「资源不存在」，运维看到 404 只会去查密钥 id 对不对，查不出真正原因。

## 失败方向

新增一个 `AUTH` 档写端点，作者忘了传 `scope`（或忘了调归属判定），行为是：**商户能改他商户的订阅、账单、
结算、套餐**，而构建全绿。原因是控制台集成测试几乎都用管理员账号（`tenantScope` 返回 `null`，
切不切片结果完全一样），商户维度的越权用例是逐个人工补的、不是系统保证的。
这与 ADR 0196 记录的历史事故同构，只是发生在写侧；三条既有守卫都不覆盖它：

- `check_console_write_guard.py`（ADR 0204）只判「这条写入口有没有显式门禁」——谁能进，不问进来后写谁。
- `check_console_write_audit.py`（ADR 0195）只判「有没有留痕」——留痕记的是 actor，不校验资源归属。
- `check_console_merchant_guard.py`（ADR 0193）只判「商户**存在性**判定是否单点且 404」——存在性不等于归属。

## 决策

### ① 归属判定收敛到一处

`ConsoleMerchantController.requireKeyOwner` 搬进 `ConsoleSupport`，改名 `requireOwnedApiKey`，
内部**只经 `tenantScope(user)`** 取范围：

```java
/** 密钥归属：管理员放行；商户只能动自己商户的密钥，越权与不存在同样 404（ADR 0193）。 */
static void requireOwnedApiKey(ConsoleUser user, String ownerMerchantId, String keyId) {
    String scope = tenantScope(user);
    if (scope != null && !scope.equals(ownerMerchantId)) {
        throw new NoSuchElementException("API Key 不存在: " + keyId);
    }
}
```

行为变化只有一处，且是修掉分叉：未绑商户的非管理员账号从 404「API Key 不存在」变成 403「账号未绑定商户」，
与其余 24 个写入口一致。越权仍然 404（与不存在不可区分，不泄露他商户资源是否存在，ADR 0193 的判据不变）。

### ② 新增第 48 个脚本 `check_console_write_scope.py`

解析器 import 复用 `check_console_tenant_scope` 的 `read_endpoints` / `read_matchers` / `gate_of`，
与 ADR 0196 / 0204 共用同一套 Java 解析。六段：

| 段 | 判据 |
|---|---|
| R1 覆盖 | 每个 `AUTH` 档写端点（白名单只有 `auth/logout`）的方法体必须出现 `ConsoleSupport.tenantScope(` 或 `ConsoleSupport.requireOwnedApiKey(`；出现第三种写法（裸 `user.merchantId().equals(` 自己比）也红 |
| R2 反向 | `ADMIN` 档写端点不得出现 `requireOwnedApiKey(`（按登录商户判的判定放进管理员入口会把管理员锁在自己商户）；每个 `requireOwnedApiKey(` 调用点必须落在 `AUTH` 档写端点里 |
| R3 切片被消费 | `String scope = ConsoleSupport.tenantScope(user);` 的同名局部变量必须在方法体里再被引用（`scope` 只出现一次 = 切片被扔掉、查询照样全平台，这是 ADR 0196 R5 的写侧版） |
| R4 单点实现 | `tenantScope(` / `requireOwnedApiKey(` 的**定义**只允许在 `ConsoleSupport`；`ConsoleSupport` 之外不得出现 `private static void requireKeyOwner(` 这类第三份，也不得出现 `user.merchantId().equals(` 手写比对 |
| R5 越权出口 | `requireOwnedApiKey` 必须抛 `NoSuchElementException`，不得抛 `IllegalArgumentException` / `ResponseStatusException`；`ApiExceptionHandler` 必须把 `NoSuchElementException` 映射到 404 |
| R6 自证计数 | 写端点 ≥ 45、`AUTH` 档 ≥ 25、需归属 ≥ 25、归属形态命中 ≥ 25、`requireOwnedApiKey` 调用 = 2、切片被消费 ≥ 20、matcher 总数 ≥ 50 |

### ③ 运行时证据

`ConsoleWriteScopeIntegrationTest` 三例：

1. 商户 A 轮换商户 B 的密钥 → 404（越权与不存在不可区分）；
2. 管理员轮换任一商户的密钥 → 200（防止收敛时把管理员放行丢掉，这是 `tenantScope` 返回 `null` 的唯一理由）；
3. 未绑定商户的商户用户轮换密钥 → 403「账号未绑定商户」（收敛后的新语义，证明两处答案统一）。

## 取舍

- **不查「scope 实参是不是传对了位置」**：静态无法判定「第一个实参还是第三个」，R1 只保证有一个集中入口被调用；
  真正的越权最后由用例层（`BillingMerchantScope.requireOwned`，ADR 0038）在数据上兜。
- **不禁 `ADMIN` 档写端点用 `tenantScope`**：管理员返回 `null`，内联传 `null` 就是「全平台」语义，
  结算的 settle/reverse/void/batch 系列刻意这么写；禁掉会把「管理员的全平台」误判成越权。
- **不做注解或拦截器统一切片**：47 个写方法参数形态各异（路径变量、请求体组件、查询参数），
  注解化之后仍要人审每个入口拿到的是哪个资源 id；ADR 0196 的「门禁写成配置」取舍同理。
- **越权返回 404 而不是 403**：403 会告诉他商户「这个资源存在但你不能动」，本身是一次信息泄露（ADR 0193）。
- **未绑商户返回 403**：那是账号配置问题，不是资源不存在；把它伪装成 404 会让运维查错方向。

## 连带

- `ConsoleMerchantController` 删掉私有 `requireKeyOwner`，两处调用改 `ConsoleSupport.requireOwnedApiKey`。
- `ConsoleIntegrationTest` 现有的三例（管理员轮换任意密钥 200、商户轮换自己密钥 200、
  商户不能操作他商户密钥 404）必须保持绿——它们是这次收敛的行为基线。
- `docs/operations.md` 新增「写入口的商户收口」小节，与 ADR 0196 的读侧切片章节对读。
- 脚本计数 47 → 48，README / AGENTS / CHANGELOG / ci.yml 同步。

## 已知限制

- R1 只判「有集中归属入口被调用」，不判它拿到的是不是该端点的资源 id；越权拦截仍依赖用例层。
- R3 用「同名局部变量引用次数 ≥ 2」当消费判据，`scope` 出现两次但第二次只是赋值给别的变量也算通过。
- `requireOwnedApiKey` 目前只有 2 个调用点；将来把密钥之外的资源也走这条路时要同步改 R6 的 `= 2`。
- 脚本只扫控制台目录下的控制器；新增在别的包里的控制台写入口不会被看见（与 0196 / 0204 的边界相同）。
