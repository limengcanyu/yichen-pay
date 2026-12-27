# ADR 0192：请求体文本的列宽上限必须显式拒绝，契约、后端常量表与建表列宽三方对齐

- 状态：已采纳
- 日期：2026-12-27
- 里程碑：M144
- 相关：ADR 0174（状态列值域以建表 CHECK 为单一来源）、ADR 0189（查询区间必须显式拒绝）、
  ADR 0172（审计落库失败的可见化与列宽守卫）、ADR 0191（错误响应的 message）、ADR 0165（校验脚本的空真）

## 背景

契约里请求体的文本属性只声明了「非空」，没声明「多长算超」：

- `type: string` 的请求体属性 **76 个**（另有流水导入 `ChannelStatementInput` 的 3 个文本字段，
  合计 79），其中声明了 `maxLength` 的只有 **5 个**，且都是 200（作废原因、工单处理说明、红冲原因）。
- 落到库里的文本，上限只存在于建表语句：`payment_order.merchant_order_no VARCHAR(64)`、
  `subscription.customer_id VARCHAR(64)`、`merchant.name VARCHAR(128)`、
  `subscription_payment_method.token VARCHAR(255)`、`merchant_webhook_config.endpoint VARCHAR(512)`……

后端对文本的校验是各聚合自己的 `requireText(value, field)`，语义只有「非空」：

```java
private static String requireText(String value, String field) {
    if (value == null || value.isBlank()) {
        throw new IllegalArgumentException(field + "不能为空");
    }
    return value;
}
```

于是「多长算超」这件事，**只有一个执行者：数据库列宽**。而 `ApiExceptionHandler` 里没有
`DataIntegrityViolationException` 的处理器，Spring 把它当未捕获异常 → 500 + `/error` 兜底体。
调用方看到的是一次「服务端故障」，而真实原因是「你的商户订单号长了 1 个字符」。

## 静默失效在哪

**一、超长请求返回 500，客户端会把它当故障重试。** 支付创建传 65 字商户订单号、订阅创建传 65 字客户号、
绑定支付方式传 256 字 token、配 Webhook 传 513 字 endpoint、建用户传 65 字用户名——这些全部在
`INSERT` 那一刻才被 PostgreSQL 拒绝。支付域的 500 会直接触发告警与重试，而重试永远不会成功：
请求体一个字都没变。这是本仓库一直在治的那类失效——**校验缺口的效果不是「拒绝」，而是「看起来像故障」**。

**二、契约给调用方的承诺不完整。** 79 个文本属性里 74 个没写 `maxLength`，按契约生成 SDK 的
客户端无法在本地拦住超长输入，只能靠线上 500 学到边界。而库里那些 `VARCHAR(n)` 就是真实边界。

**三、同一处上限存在两个数字，且互不知情。** 列宽写在 Flyway 里，校验写在 Java 里（或者干脆没写），
契约里写第三个版本（或者没写）。三者之间没有任何检查——改列宽不会有人发现校验失效，
加校验也不会有人发现契约还缺声明。

**四、有一条已经「治过一半」。** `recon_diff_ticket.remark` 在控制台批量处理里校验了 200 字
（`MAX_TICKET_REMARK`），但同一张表的开放 API 入口 `POST /api/reconciliation/tickets/{ticketId}/resolve`
一个字都不校验：513 字直接撞列宽 500。同一业务动作，两个入口两种结局。

**五、还有一个数字型静默钳制。** 迁移存量订阅的 `limit`：契约写 `minimum: 1, maximum: 1000`，
后端 `clamp()` 把 `0` 当默认值、把 `5000` 截成 `1000`，返回 200。ADR 0189 已经为 query 参数
判过这一类「钳制冒充校验」，请求体侧同样不允许。

## 决策

**一、请求体文本进入 `VARCHAR` 列之前，必须在应用层显式拒绝，不许让数据库兜底。**
新增 `io.github.rock.yichen.pay.app.support.ColumnWidths`：以 `表名.列名` 为键持有列宽，
唯一入口 `requireWithin(column, value)`——只判上限，`null` 放行（非空语义留在各聚合原有的
`requireText`，不搬动既有中文错误消息）。超宽抛 `IllegalArgumentException` → 400，
消息里带列名与实际长度：

```
字段超出列宽: merchant.name 最多 128 字，实收 200 字
```

**二、列宽只在 `ColumnWidths` 里写一次，并由脚本与建表语句双向核对。**
列宽的真实来源是 Flyway（`VARCHAR(n)` 是数据库的唯一事实），`ColumnWidths` 是它在运行时的镜像。
`check_body_lengths.py` 自带一份「列 → 宽度」登记表，同时比对 Flyway 与本表：任一侧单独改动都会红。

**三、契约必须声明 `maxLength`，数值等于后端拒绝的上限。**
16 条承接请求体文本的列（另加 `recon_diff_ticket.remark`）覆盖的 26 个请求体属性全部补 `maxLength`。
默认 `maxLength = 列宽`；已经更严的保持更严（`recon_diff_ticket.remark` 两个入口统一 200），
脚本校验 `maxLength <= 列宽`。

**四、数值上限同样不许钳制，且区间判定先于查库。** 请求体里的 `limit` 越界一律 400：
`price-migrations.limit` 由 `clamp` 改成「空取默认、否则必须在 1..1000」，并把这次判定提到
查套餐之前——越界与否不该取决于套餐是否存在，否则同一个非法值会因数据不同而得到 400 或 404。

**五、不做全局 `DataIntegrityViolationException` 兜底把 500 改成 400。** 那会把「列宽漏判」
变成一个看不见的 400，还会把 PostgreSQL 的列名与约束名回显给调用方；真正的修法是每一条入口自己拒绝，
兜底只会掩盖下一条漏判。这一条写进已知限制。

## 取舍

- **列宽表放在 app 层而不是 core。** 表名是持久化细节，放进聚合会让领域依赖库结构；
  校验点在应用服务与控制器入口，聚合只保留「非空」这一层语义。
- **`null` 放行而不是判空。** 非空语义已经在各聚合的 `requireText` 里有了中文消息
  （「商户订单号不能为空」），长度校验再判一次只会把那些消息换成「字段不能为空: 表.列」，
  既是重复也是倒退；一个入口只做一件事。
- **不引入 Bean Validation。** 项目至今没有 `spring-boot-starter-validation`，全部校验手写在
  值对象与应用服务里，错误消息是中文业务语句；为长度上限单独引入一套注解体系会分裂错误消息风格。
- **不按字节数校验。** 列宽是字符数（PostgreSQL `VARCHAR(n)` 按字符计），中文与 emoji 都算 1。
- **`maxLength` 用列宽而不是更保守的值。** 登记表的职责是「挡住数据库会拒绝的输入」；
  「业务上该更严」是产品决策，需要时单独收紧（如 `remark` 的 200）。

## 已知限制

- **不覆盖外键不存在。** `POST /api/console/users` 传一个不存在的 `merchantId`、流水导入传未知商户，
  仍是 `DataIntegrityViolationException` → 500。这是「引用不存在的对象」问题，不是列宽问题，单独一期。
- **不覆盖 `CHAR(n)` 与数值列。** 本期只做 `VARCHAR(n)` 的文本上限；`amount_minor` 这类
  靠 `Money` 与 `CHECK (amount_minor > 0)` 兜底，契约侧另行补齐。
- **`ColumnWidths` 是手写表，宽度一共出现三处。** 建表语句、脚本里的登记表、`ColumnWidths` 的
  宽度条目各自手写一份，脚本三段比对（DDL↔登记表、登记表↔运行时、登记表↔契约）。少登记一处
  脚本就红，所以「新增一列承接请求体文本」必须同时改这三处，不能只改数据库。
- **「有登记」与「被调用」分开查。** 登记表说「这一列该判多宽」，调用点检查说「这一列真的判了」。
  两者都过才算对齐——只有常量没有调用点，是「看起来防住了」的假象，正是本仓库一直在治的静默失效。
- **列宽下调仍需人工判断。** 脚本能发现 DDL 与常量表不一致，但不会告诉你「线上已有数据超宽」。

## 反向验证

脚本内部的判定编号就是下表的前六行（R1 DDL↔登记表、R2 契约↔登记表、R3 登记表↔代码、
R4 反向未登记、R5 请求体区间、R6 自证计数）；最后两行验证「不破坏时绿」与「改了实现时测试红」。

| 编号 | 破坏方式 | 期望 |
|---|---|---|
| R1 | 把登记表里 `merchant.name` 改成 100 | 脚本红：`V7` 的 `VARCHAR(128)` 与登记表不一致 |
| R2a | 契约里删掉 `payment-methods.token` 的 `maxLength` | 脚本红：契约未声明 |
| R2b | 把 `token` 的 `maxLength` 改成 300（大于列宽 255） | 脚本红：`maxLength` 超过列宽 |
| R3a | 删掉 `PaymentApplicationServiceImpl` 里 merchantOrderNo 的调用 | 脚本红：登记项缺调用点 |
| R3b | 把 `REMARK_MAX_LENGTH` 改成 300 | 脚本红：命名上限与契约 200 不一致 |
| R3c | 把 `ColumnWidths` 里 `merchant.name` 的宽度改成 100 | 脚本红：运行时宽度与登记表不一致 |
| R4 | `ColumnWidths` 里加一个没人调用、登记表也没有的列 | 脚本红：未登记的列 |
| R5 | 把 `price-migrations.limit` 改回 `Math.min` 钳制 | 脚本红：请求体上限被钳制 |
| R6 | 把登记条数断言改成 `MIN_REGISTRY = 10000` | 脚本红：自证计数（空真保护） |
| — | 不动任何文件 | 脚本绿 |
| IT | 把 `requireWithin` 改成「返回截断值」 | 6 例集成测试红 4 例，其中两例直接复现原来的 500 |
