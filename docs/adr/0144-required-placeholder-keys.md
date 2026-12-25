# ADR 0144：无默认值的占位符必须在 application.yml 里有定义

## 状态

已采纳（M96），收口 ADR 0143「不做什么」第 1 条

## 背景

ADR 0143 把「配置项 ↔ 代码读取点」的一致性做成了单向校验：**yml 里写的每个 `yichen.*` 键都必须有代码
读它**，反向刻意不做——因为绝大多数 `@Value("${yichen.x:默认值}")` 的键在 yml 里并不出现，靠默认值
与测试 properties 活着，反向会逼着把所有默认值抄进 yml。

但那一类里有一个子集性质完全不同：**没写默认值的占位符**。

```java
@Value("${yichen.new-feature.enabled}") boolean enabled   // 没有 `:默认值`
```

`yichen.new-feature.enabled` 在 yml 里不存在时，应用**启动就失败**：

```
IllegalArgumentException: Could not resolve placeholder 'yichen.new-feature.enabled' in value "${yichen.new-feature.enabled}"
```

这条路径有两处不理想：

1. 失败点在运行时（`@SpringBootTest` 起上下文、或 `docker run` 起容器），而不是提交时；
2. 报错只给键名，不给「该键本该在哪个 yml、按什么形式绑定环境变量」的线索，排查要翻半天启动链。

本仓当前只有两个这样的键：`yichen.stripe.secret-key` 与 `yichen.stripe.webhook-secret`，两者在
`application.yml` 里都定义为 `${STRIPE_SECRET_KEY:}` / `${STRIPE_WEBHOOK_SECRET:}`（绑定环境变量、
空默认值），所以**没有既存问题**——这是给未来新增的 `@Value` 加的一道提前量。

## 决策

### 1. 在 M95 的脚本里加一条窄化反向：只盯「无默认值」的占位符

`scripts/check_config_keys.py` 在扫 `${yichen.*}` 时多看一个字符：匹配结束位置紧跟 `}` 说明**没有**写
默认值（`${yichen.x:默认值}` 与 `${yichen.x:}` 都算写了），这类键进 `no_default` 集合，要求它是
`application*.yml` 的**叶子键**（叶子才可能有值）。

判据为什么是「yml 里有这个键」而不是「有环境变量」：yml 里写成 `${STRIPE_SECRET_KEY:}` 时，键在
application context 里已经有定义（默认空串），占位符能解析；环境变量是否设置只影响取到的值，不影响
能否启动。要求「键必须在 yml 里出现」正好对应「启动不会因解析失败而崩」这个真实后果。

### 2. 空默认值算「已定义」，不算裸键

`${yichen.stripe.secret-key:}` 与 `${yichen.stripe.secret-key}` 只差一个冒号，但语义差一个启动崩溃。
脚本只把前者之外的情况当裸键，已实测（见验证 3）。

### 3. 与 M95 的检查共用一个脚本、一条 CI 步骤

两条检查读的是同一份 yml 与同一批 Java 文件，拆成两个脚本要多扫一遍源码、多一条 CI 步骤，收益为零。
输出上仍分成两条失败信息，因为修法不同：孤儿键是「删 yml 或加读取点」，裸键是「在 yml 补定义」。

## 不做什么

1. **不把反向推广到所有占位符**。带默认值的键在 yml 里不出现是常态（M95 的 63 个占位符键里绝大多数
   如此），要求它们全部出现在 yml 会让 yml 变成第二套默认值的副本。
2. 不校验 yml 里 `${ENV_NAME:默认值}` 的**环境变量名**是否与文档一致。这需要把 `docs/` 与 compose
   一起解析，属另一件事；当前靠 `docker-compose.yml` 与 README 的人工核对。
3. 不检查 profile 覆盖（`application-prod.yml`）里有没有更严的约束。当前仓库只有一个 yml。
4. 不分辨「裸键是故意留给运维的必填项」与「忘了写默认值」。若哪天确实需要一个必填项，把它绑到
   `${ENV:}` 并在 yml 里定义即可，语义与「必填」一致且不会让本地启动崩。

## 已知限制

1. 只在**字面前提**下成立：占位符必须写成 `${yichen.x}` 形式。用变量拼出来的键（`"${yichen." + name + "}"`）
   扫不到，也不会进 `no_default`（当前 0 处）。
2. 只看 `src/main` 的 Java。测试里的裸占位符不在范围内——测试有 `application-test.yml` 与
   `@DynamicPropertySource` 两条覆盖路径。
3. yml 侧仍只认叶子键。把裸键写成中间节点（`yichen.stripe:` 下面什么都没有）不会被当作已定义。
4. 不验证「yml 里的绑定表达式本身能不能解析」：`secret-key: ${STRIPE_SECRET_KEY:}` 合法，
   但写成 `secret-key: ${STRIPE_SECRET_KEY` （少右括号）脚本看不出来，由 Spring 启动时报错。

## 验证

- 首跑：`python3 scripts/check_config_keys.py` →
  `[OK] 61 个 yml 叶子键全部可溯源：占位符/条件注解 67 个键，@ConfigurationProperties 4 个前缀；
  2 个无默认值占位符都在 yml 里有定义`。两个裸键即 `yichen.stripe.secret-key` 与
  `yichen.stripe.webhook-secret`。
- 反向验证三处，两红一绿：
  1. 把 `@Value("${yichen.audit.retention.batch-size:1000}")` 改成
     `@Value("${yichen.audit.retention.batch-size-x}")`（同时去掉默认值）→ 报
     `1 个占位符没有默认值，yml 里也没定义：yichen.audit.retention.batch-size-x`；
  2. 从 yml 删掉 `secret-key: ${STRIPE_SECRET_KEY:}` 一行 → 报
     `yichen.stripe.secret-key`（键名精确，直接指向要补的位置）;
  3. 给 `@Value("${yichen.stripe.secret-key}")` 补一个空默认值（`${yichen.stripe.secret-key:}`）→ 仍 `[OK]`，裸键计数从 2 变 1。
     证明判据确实是「有没有写默认值」而不是「键名是否出现过」。
- 三处改动都已回滚，工作区干净后才提交。
