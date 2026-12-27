# ADR 0189：查询参数的契约区间必须在后端显式拒绝——静默钳制让「看着能用」骗过所有人

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M141
- 相关：ADR 0159（GET query 参数三方一致）、ADR 0168（契约枚举溯源）、ADR 0165（校验脚本的空真）、
  ADR 0188（分页元素类型守卫）

## 背景

ADR 0159 把 GET query 参数的三方一致性守起来了：契约声明的参数，前端与后端都得有同名同序的那个。
但它守的是**参数存不存在**，从没问过**参数取什么值算合法**。

契约里带数值区间的 query 参数一共 **41 个条目**（70 行 `minimum` / `maximum`），分两族：

| 族 | 条目 | 契约区间 |
|---|---|---|
| 12 个分页端点的 `page` / `size` | 24 | `page` 只有 `minimum: 0`；`size` 多为 `1..100`，`manual-reviews` 是 `1..200` |
| 17 处 `limit` | 17 | 账本三处 `1..1000`；结算月报 `1..1000`；其余多为 `1..200`；开放 API 五处原本只有 `maximum: 200` |

后端的处理分成四种，没有一种是「显式拒绝」：

```java
// ConsoleSupport（page / size，12 个分页端点共用）
static int page(int page)     { return Math.max(page, 0); }
static int pageSize(int size) { return Math.min(Math.max(size, 1), 100); }

// 账本三处 limit
queryRepository.ledgerIntegrity(null, Math.max(1, Math.min(limit, 1000)));

// 结算月报：负数不是报错，而是「回落默认值」，比截断更隐蔽
private static int clamp(int limit) {
    if (limit <= 0) { return DEFAULT_LIMIT; }
    return Math.min(limit, MAX_LIMIT);
}

// manual-reviews：自己另写一份钳制，上限还是 200 而不是 100
int safeSize = Math.min(Math.max(size, 1), 200);

// 其余 12 处 limit：一个值都不判，直接透传给 service
return statements.list(batchId, ConsoleSupport.tenantScope(user), limit).stream()
```

## 静默失效在哪

`?size=500` 时，契约承诺的有效域是 `1..100`，超出即无效值。合理回答是 400 并说明合法区间。
实际返回 200，`items` 里 100 条，`size` 字段也报 100。客户端拿到的东西**看起来完全正常**：
状态码 200、结构对、字段齐。它唯一能察觉不对的方式，是把自己请求的 500 和响应的 100 比一下——
而分页组件通常不这么比。

于是出现一种最难查的故障：某个页面「就是少了一些数据」。没有异常、没有日志、没有指标，
运维看到监控全绿，用户看到列表能翻，只有人在数总数时才会发现少了。

结算月报那处更阴：`limit=-5` 不报错，回落 `DEFAULT_LIMIT=200`。调用方传了一个明显非法的值，
拿到的是一份看起来完全正常的 200 条报表。

同一个控制台里 `size` 的上限还有两个值：11 个分页端点是 100，`manual-reviews` 是 200。
前端若不传 `size` 看不出差别，一旦复用同一个「每页条数」下拉，同一份选择在不同页面得到
不同的截断结果，而且都返回 200。

同一族的第三个证据在测试里：`ConsolePlanIntegrationTest` 两处请求写的是 `?size=200`，
契约上限是 100，测试一直全绿——因为它只需要不到 100 条数据。**契约说 100、调用方在用 200、
后端悄悄截到 100，三方各自为政，没有一方知道另两方在干什么。**

本期把这一族收口。

## 决策

**一、区间以契约为单一来源，越界一律 400。**

新增 `io.github.rock.yichen.pay.app.support.QueryRanges`（public，控制台与开放 API 共用），
越界抛 `IllegalArgumentException`，由 `ApiExceptionHandler.badRequest` 映射成 400 且错误体带
`message`，不引入新异常类型、不改 handler。

**抛出类型为什么不是 `ResponseStatusException`。** 第一版用的是 `ResponseStatusException(BAD_REQUEST)`，
400 确实生效了，但落到 Spring 默认 `/error`，响应体只有
`{"timestamp":…,"status":400,"error":"Bad Request","path":…}`——说不出是哪个参数越界。新测试断言
「错误体点名参数」时四处失败，才发现 400 成立了、诊断信息却没有：等于把「静默」从状态码挪到了
错误文案上。改用 `IllegalArgumentException` 后，既有的 `badRequest` 处理器会给
`{"message":"size 必须位于 1 到 100 之间"}`，同时 `requireOrderedDays`（ADR 0069）也一并换成同一
形态，日期区间与数值区间不再一个带 message、一个只有 `Bad Request`。

放在 `app.support` 而不是 `ConsoleSupport` 里，是因为开放 API（`io.github.rock.yichen.pay.app.api`）
的 5 处 `limit` 也要同一份校验；`ConsoleSupport` 是 package-private 的，跨包用不了。抄两份
`requireRange` 是本期正在消灭的那种「两处手抄」。

```java
public static int requireRange(String name, int value, int min, int max) {
    if (value < min || (max != NO_UPPER_BOUND && value > max)) {
        String range =
                max == NO_UPPER_BOUND ? "不小于 " + min : "位于 " + min + " 到 " + max + " 之间";
        throw new IllegalArgumentException(name + " 必须" + range);
    }
    return value;
}
```

`NO_UPPER_BOUND`（`Integer.MAX_VALUE`）作为「无上界」的显式标记，对应 12 个 `page` 只有
`minimum: 0`、没有 `maximum` 的契约形态——脚本认得这个常量，不会把「无上界」误判成漏写上界。

**二、把 `ConsoleSupport.page` / `pageSize` 的钳制换成拒绝。**

```java
static int page(int page)     { return QueryRanges.requireRange("page", page, 0, QueryRanges.NO_UPPER_BOUND); }
static int pageSize(int size) { return QueryRanges.requireRange("size", size, 1, 100); }
```

改在这两个 helper 上，11 个分页端点一次覆盖 22 个条目。签名不变，调用点一行不动。

**三、17 处 `limit` 全部换成 `requireRange`，数值与契约字面量一致。**

包括原先四种写法的全部：账本三处钳制、结算月报的「负数回落默认」、`manual-reviews` 的
第二份钳制、以及 12 处直接透传。`manual-reviews` 的上限保持 200，不擅自统一到 100：
本期收口的是「写下来必须执行」，不是「所有 size 上限都得相等」。

**四、开放 API 五处只有上界的 `limit` 补 `minimum: 1`。**

`/api/plans`、`/api/plans/{planId}/prices`、`/api/subscriptions`、
`/api/subscriptions/{subscriptionId}/invoices`、`/api/subscriptions/{subscriptionId}/payment-methods`
的 `limit` 原本只写 `maximum: 200`，下界靠默认值兜着。既然后端要 `1..200`，契约就得这么写——
否则「`limit=0` 返回 400」变成契约没承诺的额外拒绝。

**五、`manual-reviews` 的 `page` / `size` 补结构化区间。**

该端点的 `size` 描述里早就写着「每页条数（1–200，默认 20）」，但 `schema` 里没有
`minimum` / `maximum`。散文说了、结构化字段没说、后端钳到 200——三者中只有散文在说真话，
而散文无法被任何脚本比对。本期补齐让它进入管辖。

**六、新增第 32 个校验脚本 `check_query_ranges.py`。**

四段判定，逐组对齐：

1. 契约侧：解析 `paths` 下每个 operation 的 `parameters`（`$ref` 到 `components.parameters`
   要展开，`schema` 的 `$ref` 也要展开），取 `in: query` 且有 `minimum` 或 `maximum` 的，
   得到 `(方法, 路径, 参数名, min?, max?)`。
2. 后端侧：解析每个控制器的类级 `@RequestMapping` 前缀与 `@GetMapping` 等映射（`@GetMapping("/x")`
   与无参 `@GetMapping` 两种写法都要认），用括号配平截出方法体与签名，找该名字的 `int` 型
   `@RequestParam`，记录形参名。
3. 判定：
   - 方法体里有 `requireRange("<name>", <形参>, <min>, <max>)` → 绿，实参数值必须与契约**相等**；
   - 或走 `ConsoleSupport.page` / `pageSize` 这两个已收口的 helper → 区间从 helper 的定义里读，
     同样比数值；
   - 方法体里有 `Math.min(...)` / `Math.max(...)` 包住该形参 → 红「静默钳制」；
   - 两者都没有 → 红「未做边界校验，直接透传」。
4. 自证计数：契约侧命中的条目必须 ≥ 8，后端侧解析到的 `int` 型 query 参数必须 ≥ 8。两侧任何
   一个扫到 0 条，不许报 OK（ADR 0165）。

自证阈值取 8 而不是 41：这是「解析器还活着」的下限，不是「覆盖率」的断言。真正防漏的是
契约侧与后端侧**双向**报错——契约有而后端找不到 `@RequestParam` 会红，后端有而契约没区间不报
（那属于未声明空白，见已知限制 1）。

**七、测试跟着改，反向用例打在真实的判定分支上。**

- `ConsolePlanIntegrationTest` 两处 `?size=200` 收敛到 `?size=100`：调用方回到契约域内，不是
  为了让测试变绿而把断言放宽。
- 新增 `ConsoleQueryRangeIntegrationTest`：分页 `size`、`page`、账本 `limit`（1000 上界）、
  结算 `limit`（200 上界）、`manual-reviews` `size`（200 上界）各越界一次，断言 400 且错误体
  里有参数名；边界值（`size=1`、`size=100`、`limit=1000`、`page=0`）断言不被误拒。

## 取舍

**不引 Jakarta Validation（`@Min` / `@Max` / `@Valid`）。** 当前 `yichen-pay-app` 里
`@Min` / `@Max` / `@Size` / `@Valid` 出现 0 次。引入之后每个参数要写两处（注解 + 契约），
而注解的 `max` 数值无法被脚本从契约反证——反而多一处手抄。`requireRange` 在方法体里显式调用，
脚本能读到实参并与契约比数值，链条是闭合的。

**不把「范围外静默截断 / 回落默认」保留为特性。** 有人会说分页上限截断是「容错」。但契约已经把
上限写成 `maximum: 100`，它就是有效域而不是建议值；真要容错，正确做法是不写 `maximum`，
而不是写了不执行。两者不能同时成立。

**不改契约去迁就 `?size=200`。** 100 是产品选择（一页 100 行在控制台已经过长），测试里的 200
是随手写的。迁就调用方等于让契约的数值变成「谁的调用大就改成谁」。

**不顺手统一 100 与 200 两个上限。** 收口的是「写下来必须执行」，不是「所有 size 上限都得相等」。
统一上限要动前端下拉与分页体验，属于产品改动，混进本期会让反向验证失真（分不清「区间未执行」
与「上限值不同」两类红）。

**不覆盖契约里没声明区间的参数。** 控制台还有若干 `limit` 与全部 `size` 之外的整数参数在契约里
只有 `type: integer`。契约不声明，脚本就无从比对——本期不替它们「补声明」，那要重新决定每处的
合理上限（见已知限制 1）。`manual-reviews` 与开放 API 五处之所以纳入，是因为它们的散文或默认值
**已经暗示**了区间，属于「写下来的（或显然的）没被执行」，与本期的命题同构。

## 已知限制

1. 只覆盖契约已声明数值区间的 41 个条目。契约里只有 `type: integer`、没有任何区间的整数参数
   （如若干内部 `limit`）仍是未声明的空白，不在本期范围内。
2. 请求体属性侧的约束（`expMonth: 1..12`、`last4: pattern ^\d{4}$`、`merchantOrderNo: minLength 1`
   等 20 余处）完全没动。那需要另一条「请求体校验」守卫，形态与本期不同（`@Min` 注解或自定义
   validator），单独开期。
3. 只认 `int` 型 `@RequestParam`。若将来某参数改成 `Integer` 或 `long`，脚本解析不到形参，
   契约侧会报「后端找不到读它的 int 型 @RequestParam」而红，不是假绿。
4. 错误文案固定为「`<参数名>` 必须 `x` 到 `y` 之间」/「必须不小于 `x`」。改文案不影响判定
   （脚本认 `requireRange` 调用与实参，不认字符串），但 `ConsoleQueryRangeIntegrationTest` 的
   断言认参数名，改文案时要同步。
5. `?size=abc` 这类类型错误的 400 仍由 Spring 的 `MethodArgumentTypeMismatchException` 产生，
   文案与本期不同。两条路径都是 400，不影响契约承诺。
6. `Report` / `clamp` 这类「负数回落默认值」的写法在服务层内部可能还有（本期只清了 HTTP 边界的
   那一层）。服务层内部调用不走 `requireRange`，属于调用方契约问题，不在本期范围。
7. 脚本认 `ConsoleSupport.page` / `pageSize` 这两个 helper（区间从 helper 定义里读），并且能识别
   helper 自己退化成 `Math.min/max` 的情况。后者是反向验证 R1 逼出来的：第一版只认调用点方法体里
   的 `Math.min/max`，把 helper 改回钳制后调用点被报成「未做边界校验」——方向虽红，文案却指错了
   地方。若将来把 helper 挪到别的类，要同步 `check_query_ranges.py` 的 `SUPPORT` 常量。

## 反向验证

八段，全部打在真实的判定分支上，每段独立：

| 段 | 动作 | 期望 |
|---|---|---|
| R1 | `pageSize` 改回 `Math.min(Math.max(size, 1), 100)` | 红：11 个分页端点的 `size` 静默钳制 |
| R2 | `ledgerIntegrity` 的 `requireRange` 上界改成 `2000` | 红：与契约 `1..1000` 数值漂移 |
| R3 | `driftScan` 去掉 `requireRange` 直接透传 | 红：未做边界校验 |
| R4 | `page` 的 `requireRange` 下界改成 `1` | 红：与契约 `minimum: 0` 不等 |
| R5 | 契约把 `/payments` 的 `size` `maximum` 改成 `500` | 红：后端仍是 100 |
| R6 | `manual-reviews` 的 `size` 改回 `Math.min(Math.max(size, 1), 200)` | 红：`size` 静默钳制 |
| R7 | 后端把 `coverage` 的 `limit` 校验删掉 | 红：未做边界校验（第 41 条链路） |
| R8 | 不动任何文件 | 绿：41 个条目全部配上、数值全部相等 |

R8 是回归段（`want_red=False`），其余七段要求红。
