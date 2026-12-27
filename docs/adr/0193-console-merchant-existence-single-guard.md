# ADR 0193：「商户不存在」必须只有一个出口，且是 404

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M145
- 相关：ADR 0192（请求体文本的列宽上限，记录了本轮缺口）、ADR 0191（错误响应的 message）、
  ADR 0166（错误码表与后端异常映射双向一致）、ADR 0165（校验脚本的空真）、ADR 0021（按商户配额）

## 背景

控制台里「按某个商户写东西」的入口一共 9 个，它们都在做同一件事——先确认这个商户真的存在：

| 入口 | `merchantId` 来自 | 今天怎么判 | 今天的结果 |
|---|---|---|---|
| `POST /api/console/merchants/{merchantId}/status` | 路径 | `UPDATE` 影响 0 行 | 404 |
| `POST /api/console/merchants/{merchantId}/quota` | 路径 | `UPDATE` 影响 0 行 | 404 |
| `POST /api/console/merchants/{merchantId}/api-keys` | 路径 | 内联 `merchantExists` + `IllegalArgumentException` | **400** |
| `POST /api/console/users` | 请求体 `merchantId` | 内联 `merchantExists` + `IllegalArgumentException` | **400** |
| `PUT /api/console/merchants/{merchantId}/webhook` | 路径 | 私有 `requireMerchant` | 404 |
| `POST /api/console/settlements` | 请求体 `merchantId` | 内联 `merchantExists` + `NoSuchElementException` | 404 |
| `POST /api/console/settlements/monthly/statements` | 请求体 / 会话 | 内联 `merchantExists` + `NoSuchElementException` | 404 |
| `POST /api/console/settlements/monthly/statements/batch` | 请求体 `merchantIds`（带 `trim()`） | 内联 `merchantExists` + `NoSuchElementException` | 404 |
| `POST /api/console/plans` | 请求体 `merchantId` | 不判 | **500** |

外加一个只读入口 `GET /api/console/merchants/{merchantId}/api-keys` 与
`GET /api/console/settlements/monthly/statements` 也各自手抄了一份判定。

也就是说，同一个条件有 **5 种写法、3 种结果**：私有 helper 两份（4 行同文案逐字复制）、内联
`merchantExists` 五处、`UPDATE` 影响行数两处、完全不判一处。

## 静默失效在哪

**一、同一个条件，三种状态码。** 「商户号写错了」在 `POST /api/console/users` 上是 400，
在 Webhook 上 404，在 `POST /api/console/plans` 上是 500。前端对 404 有「对象不存在」的处理分支，
对 400 走的是「参数非法」，对 500 走的是「服务异常」——三处同因不同果，页面上一个说「填错了」、
一个说「没这个商户」、一个说「服务挂了」。

**二、建套餐传未知商户号直接 500。** `plan.merchant_id` 是 `REFERENCES merchant (id)` 的外键，
`ConsolePlanController.create` 把管理员传的 `merchantId` 原样递给 `PlanApplicationService.createPlan`，
没做存在性判定：`INSERT` 那一刻外键违约 → `DataIntegrityViolationException` → 500 + `/error`。
这是 ADR 0192 结尾写下的「单独一期」。500 会进告警、会被客户端重试，而重试永远不会成功。

**三、trim 不一致。** 批量出单对 `merchantIds` 逐个 `trim()` 后再判，其余入口不 trim。
同一个 `" MRC-DEFAULT "`（前后带空格）在批量出单里能过、在单份出单里 404。

**四、契约里没有这个 404。** `consoleCreateUser`、`consoleCreateMerchantApiKey` 只声明了 400，
`consoleCreatePlan` 只声明 400/409 —— 契约上「这个操作不会返回 404」，而改完之后它恰恰返回 404。
SDK 与文档读者按契约写分支的，永远接不到「商户不存在」。

**五、判定点会继续长。** 新增一个按商户写的入口，最自然的写法是「直接 insert，外键兜底」或者
「照抄旁边那段 `merchantExists`」。没有任何机制要求它先判存在，于是下一个入口仍会 500 或 400。

## 决策

**1. 唯一入口 `ConsoleSupport.requireMerchant(ConsoleAdminRepository, String)`。**

```java
static String requireMerchant(ConsoleAdminRepository admin, String merchantId) {
    String id = merchantId == null ? null : merchantId.trim();
    if (id == null || id.isEmpty() || !admin.merchantExists(id)) {
        throw new NoSuchElementException("商户不存在: " + (id == null ? merchantId : id));
    }
    return id;
}
```

`NoSuchElementException` 在 `ApiExceptionHandler` 里已映射为 404 + `{"message": …}`（ADR 0166），
不需要新异常类型。返回归一化后的 id，**调用方必须使用返回值**，否则「判存在用 trim 后的、
写库用没 trim 的」仍然会外键违约。

**2. 9 个写入口第一段调用它，两个私有 helper 删除，两处内联 400 改成 404。**
`createApiKey`、`createUser` 由 400 变 404；`updateMerchantStatus`/`updateMerchantQuota` 前置
`requireMerchant`，原来的「`UPDATE` 影响 0 行」降级为 `IllegalStateException`（判过存在还 0 行
就是真异常，不是「商户不存在」）。

**3. `consoleCreatePlan` 在 `owner != null` 时先判存在。** 管理员不指定商户时 `owner` 为空，
由用例层回落到默认商户（启动时创建），这里不重复解析。

**4. 契约补 3 处 404**：`consoleCreateUser`、`consoleCreateMerchantApiKey`、`consoleCreatePlan`。

**5. `scripts/check_console_merchant_guard.py`（第 36 个校验脚本）**，六条规则：

- R1 单点实现：`merchantExists(` 只允许出现在 `ConsoleAdminRepository` 与 `ConsoleSupport`；
  控制台控制器里出现即 FAIL（顺带禁止再养出一份私有 `requireMerchant`）。
- R2 结构覆盖：登记表里每条 `(控制器文件, java 方法, http 方法 + 路径)` 的方法体里必须出现
  `ConsoleSupport.requireMerchant(`。
- R3 反向不漏：扫 `app/console` 下所有写方法（`@PostMapping` / `@PutMapping` / `@PatchMapping` /
  `@DeleteMapping`），方法签名里有 `@PathVariable("merchantId")`，或 `@RequestBody` 的 record
  声明了 `merchantId` 组件，就必须出现在登记表里。
- R4 出口形态：`ConsoleSupport.requireMerchant` 方法体必须抛 `NoSuchElementException`，
  且不得出现 `IllegalArgumentException` / `ResponseStatusException`；`ApiExceptionHandler`
  必须把 `NoSuchElementException` 映射到 `NOT_FOUND`。
- R5 契约：登记表每条在 `docs/openapi.yaml` 里必须声明 `404`。
- R6 自证计数：登记的入口数必须 >= 9 且等于实际解析到的条数（防空真）。

**6. 不引入全局 `DataIntegrityViolationException` → 404 处理器。** 理由同 ADR 0192：它会把
「我们漏判的每一处外键」都包装成看起来正常的 404，缺口的信号被抹掉。漏判要显式 500，然后补判。

## 取舍

- **400 → 404 是可见的行为变更。** 调用方按 400 写分支的会看到 404。理由：语义是「你引用的对象
  不存在」，与 Webhook、结算、月度出单一致；控制台前端只展示 message，不按码分支，无前端改动。
- **只收敛 `merchant` 这一个被引用的对象。** `plan` / `subscription` / `invoice` 的归属校验在各自
  用例层（`BillingMerchantScope.requireOwned`、`requireInvoice`），已经统一，不搬到控制台来。
- **helper 放 `app.console.ConsoleSupport`，不放 `app.support`。** 它依赖 `ConsoleAdminRepository`
  （控制台专属仓储），放到通用包里会把控制台仓储变成通用包的依赖。
- **trim 归一放在 helper 里。** 副作用是以前带空格的 `merchantId` 从 404 变 200。更宽容，但不掩盖
  输入错误以外的任何问题；反过来「判的时候 trim、写的时候不 trim」才是真正的坑。

## 已知限制

- 只判「存在」，不判状态：停用（`SUSPENDED`）的商户仍可被管理员建用户、建套餐、配 Webhook——
  这些是管理动作本身合法，停用只影响开放 API 鉴权（ADR 0015）。
- 每个入口一次 `merchantExists` 查询，9 个入口各一次，不做缓存。控制台管理面 QPS 低，不引入一致性问题。
- 全局 `DataIntegrityViolationException` 仍是 500（有意保留，作为漏判的显式信号）。
- 本脚本只覆盖控制台控制器；开放 API 的商户来自 API Key，天然存在，不在范围内。

## 反向验证

脚本内部规则逐条可红（R1–R6，与上一节的六条判定一一对应）：

| 反向用例 | 期望 |
|---|---|
| R1：把 `merchantExists(` 塞回任一控制台控制器 | FAIL |
| R2：删掉 `ConsolePlanController.create` 里的 `requireMerchant` 调用 | FAIL |
| R3：新增一个带请求体 `merchantId` 的写入口但不登记 | FAIL |
| R4：helper 改抛 `IllegalArgumentException` | FAIL |
| R5：删掉契约里 `consoleCreatePlan` 的 `404` | FAIL |
| R6：清空登记表 | FAIL（空真） |

集成测试（`ConsoleMerchantGuardIntegrationTest`）：9 个入口传未知商户号一律 404 且 message 为
`商户不存在: <id>`；`POST /api/console/plans` 由 500 变 404；`merchantId` 前后带空格在
`POST /api/console/settlements` 上由 404 变 201（归一化生效）。
