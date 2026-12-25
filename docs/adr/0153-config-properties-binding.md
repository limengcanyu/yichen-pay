# ADR 0153：`@ConfigurationProperties` 的字段必须与 application.yml 的键成对（字段 ↔ 键 ↔ 默认值）

- 状态：已采纳
- 日期：2026-12-25
- 关联：ADR 0143（yml 里的每个配置项必须有代码读它）、ADR 0144（无默认值占位符必须有定义）、
  ADR 0146（compose 与 yml 默认值一致）、ADR 0063（账本一致性巡检）

## 背景

ADR 0143 只守了一个方向：**yml → 代码**（写进 yml 的键必须有人读）。反方向没人看：
**配置类的字段 → yml 的键**。现状四个 `@ConfigurationProperties` 类（`WebhookProperties`、
`RefundProperties`、`ConsoleProperties`、`LedgerIntegrityProperties`），展开成 22 个键路径。

- 字段在 yml 里没有对应键时，Spring 拿字段初始化器（或 Java 隐式默认值）活着，**不报任何错**。
  `yichen.ledger.integrity.*` 就是这样：`docs/operations.md` 第 98 行写着「巡检默认关闭
  （`yichen.ledger.integrity.enabled=false`），cron 每天 04:40」，而 `application.yml` 里
  **连 `yichen.ledger` 这一段都没有**——运维照文档去 yml 找这个键，找不到，只能猜环境变量名
  （relaxed binding 确实认 `YICHEN_LEDGER_INTEGRITY_ENABLED`，但没人告诉他要这么猜）。
- 字段默认值与 yml `${ENV:默认值}` 的默认值是**两份独立的真相**。改一处忘另一处时，
  「yml 里有这个键」与「键被 profile 覆盖 / 被删掉」两条路径给出不同行为，而且只有后者会静默生效。
- 同一前缀下如果出现第二个 `@ConfigurationProperties` 类，两边的字段会各自尝试绑定同一批键，
  不属于自己的键按 `ignoreUnknownFields = true` **静默丢弃**——两个类各自以为自己拿到了配置。

M95 / M96 / M97 / M98 把 yml 与 compose、占位符、默认值之间的三条边都咬住了，唯独
「配置类字段」这一侧还是空白。

## 决策

新增 `scripts/check_config_properties.py`（纯 stdlib，口径与 ADR 0143 的 yml 叶子解析一致），按注解前缀
递归展开字段成键路径，做三件事：

1. **存在性（字段 → yml 键）**：每个键路径在 `yichen-pay-app/src/main/resources/application*.yml`
   里必须有叶子键。缺失即失败，修复方式是补 yml（带 `${ENV:默认}`）或写进 `ALLOWED_MISSING` 并说明理由。
2. **默认值一致（字段初始化器 ↔ yml 占位符默认值）**：两侧都有显式默认值时，归一化后必须相等。
   - 字段侧：有初始化器的字面量（`5`、`""`、`"MRC-DEFAULT"`）归一化后参与比较；`boolean` / 整型
     没有初始化器时按 Java 隐式默认值 `false` / `0` 参与比较；`String` / 对象 / 集合没有初始化器时
     跳过（`null` 与空串不可比，硬比只会制造噪音）。
   - yml 侧：`${NAME:默认}` 取默认部分（嵌套占位符按花括号配对取最外层），纯字面量取字面量本身；
     `${NAME}` 无默认值时不参与比较（由 ADR 0144 守）。
   - 归一化：去引号、`true/false` 小写、去掉数字两侧空白。
3. **前缀独占**：同一个 `prefix` 只允许一个 `@ConfigurationProperties` 类。两个类抢一个前缀时，
   键会被两边分别尝试绑定，不认识的静默丢弃，只有真的少了值才会在运行期暴露。

**前缀下不属于该类字段的键**（由 `@Value` 读，例如 `yichen.webhook.poll-interval-ms`、
`yichen.console.ledger.lock-timeout-ms`）不算违规，但脚本会统计它们，并要求每个都能被 `@Value` /
`@ConditionalOnProperty` 精确读到——这条与 ADR 0143 的精确键集合咬合：**两边的口径必须一致**，
否则要么 M95 漏判，要么这里误报。

守卫：配置类 ≥ 4、展开键 ≥ 20、yml `yichen.*` 叶子 ≥ 50。解析器静默退化（注解写法变了、类被拆走）
时直接失败，而不是报 OK。

**修复**：`application.yml` 补 `yichen.ledger.integrity` 三个键，默认值与代码字段一致
（`enabled: false`、`scan-limit: 200`、`alert-threshold: 1`），行为不变，只是把「文档里承诺的开关」
落到 yml 上，并让它可被环境变量覆盖。

CI 加在 docs job「校验 application.yml 里的配置项有代码读它」之后。

## 关键取舍

1. **不给每个字段都补 yml 键就报错，是有意的**。字段有默认值、Spring 也允许「yml 不写」，
   但那样「有这个开关」只藏在代码里：运维读 `application.yml` 看不到，改配置时无从下手。
   让 yml 成为配置项的**唯一目录**，代价是每个新字段都要补一行 yml。
2. **默认值只比「两侧都显式」的**。`String` 字段无初始化器时是 `null`、yml 给 `""` 是空串，
   两者在业务上一般等价，硬比会天天误报；`boolean` / 整型有 Java 隐式默认值，可以安全地比。
3. **不做 `spring-boot-configuration-processor` 元数据**。它能给 IDE 提示，但不校验一致性，
   加一个注解处理器换不来这条检查，反而多一个构建期依赖。
4. **不校验类型（字符串 vs 数字 vs 时长格式）**。类型不匹配 Spring 绑定时会直接抛
   `BindException`，启动即失败，属于「会炸」而不是「静默」，不在本族范围内。
5. **豁免要写理由且未命中即报失效**（同 ADR 0146 的 `compose-default-ok` 精神），避免白名单变成垃圾场。

## 已知限制

- 只展开本文件内定义的嵌套类；`@NestedConfigurationProperty` 引用**另一个文件**里的配置类时不展开，
  遇到会按叶子处理并计入「无法展开」的计数
- `List` / `Map` / `Set` / 枚举 / `Duration` / `DataSize` 等 JDK 类型一律当叶子，不检查元素字段
- 只认 `private` 字段；用 getter/setter 手写绑定的老式类不在覆盖范围（本仓没有）
- 只读 `src/main/resources` 的 yml，不读测试 resources 与 profile 文件里的临时覆盖
- 不比对注释与文档里的键名（`docs/operations.md` 里的 `yichen.ledger.integrity.enabled=false`
  靠人肉保持一致）

## 验证

首跑：

- 存在性报 **3 条**（`yichen.ledger.integrity.enabled` / `scan-limit` / `alert-threshold`），
  与 `docs/operations.md` 的承诺对得上，补 yml 后归零
- 默认值一致：22 组成对项全部相等（`WebhookProperties` 14 组、`RefundProperties` 2 组、
  `ConsoleProperties` 3 组含嵌套 `admin.username`/`admin.password`、`LedgerIntegrityProperties` 3 组），
  0 处不一致；没有「字段无初始化器且非基本类型」而被迫跳过默认值比对的键
- 前缀独占：4 个类 4 个前缀，无冲突；前缀下的非字段键 9 个，全部由 `@Value` 精确读到
- 反向验证六处全红并已还原：
  1. 删 yml 的 `yichen.refund.recovery-batch-size` → 「缺键」
  2. 把 `${YICHEN_WEBHOOK_MAX_ATTEMPTS:5}` 改成 `:6` → 「默认值不一致：代码=5 yml=6」
  3. `RefundProperties.recoveryBatchSize` 改名 `recoveryBatch` 而 yml 不改 → 同时报「缺新键」与
     「旧键落在 `yichen.refund` 前缀下，既不是字段也没被 @Value 读到」
  4. 新建 `ExtraWebhookProperties` 复用 `prefix=yichen.webhook` → 「前缀冲突」+ 新类的字段缺键
  5. 在 `yichen.refund` 段下加 `unknown-thing: 1` → 「既不是字段也没被 @Value 读到」
  6. 把 `yichen.ledger.integrity.scan-limit` 写进 `ALLOWED_MISSING`（键已存在）→ 「豁免已失效」
