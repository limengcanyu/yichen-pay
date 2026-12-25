# ADR 0143：application.yml 里的每个配置项都必须有代码读它

## 状态

已采纳（M95）

## 背景

Spring 对「配置项写了但没人读」是**完全沉默**的：

- yml 里 `yichen.refund.lock-timeout-ms` 被写成 `lock-timeout`，而 `@Value("${yichen.refund.lock-timeout-ms:3000}")`
  照样注入 3000——运维改了 yml、重启、行为没变，日志里没有一行提示；
- 新增功能时先在 yml 补一段配置，代码里键名少一个 `s`，`@Value` 的默认值接管，测试也覆盖不到；
- `@ConfigurationProperties` 未加 `@Validated`，未知键默认忽略（`ignoreUnknownFields = true`），
  字段名拼错后字段停在 Java 侧默认值，与 yml 里写的数字无关。

三类现象的共同点：**yml 是运维唯一的操作面**，但 yml 与服务端读取点之间只有人脑这根线。已有的门禁都
不覆盖它——`mkdocs build` 不看 yml，Java 测试用的是 `@DynamicPropertySource` / `application-test.yml`
自己的值，`spotless` 只管格式。这与 ADR 0140（规则/测试/文档的名字对齐）、ADR 0141（指标名可溯源）、
ADR 0142（前端路径命中契约）是同一类问题：**不是代码写错，而是两处该一致的地方没人检查**。

## 决策

### 1. 新增 `scripts/check_config_keys.py`，只做「yml → 代码」一个方向

扫 `yichen-pay-app/src/main/resources/application*.yml` 的全部**叶子键**（`key: value` 形式，跳过注释
行、列表项 `- `、多行块），筛出 `yichen.` 前缀的，要求每个键都能被下面的三种读取形态之一解释：

1. **占位符**：任意位置出现的 `${yichen.x.y}`（覆盖 `@Value`、`@Scheduled(cron/fixedDelayString)`、
   `@Scheduled(initialDelayString)` 等所有 `${}` 用法）。嵌套写法 `${yichen.reconciliation.provider:
   ${yichen.gateway:fake}}` 由同一个正则逐次命中，两个键都会进集合。
2. **`@ConditionalOnProperty`**：`name = "yichen.x"` 与 `prefix = "yichen.rate-limit", name = "enabled"`
   两种写法都要拼出完整键；`name = {"a","b"}` 按逗号拆开。
3. **`@ConfigurationProperties(prefix = "P")`**：以 `P.` 开头的键逐段下降，每一段都要是该属性类里
   存在的字段名（同一文件内所有 `private <Type> <name>`，含内部类的字段）。

反向（代码里引用了 yml 没写的键）**刻意不做**：本仓 63 个占位符键里绝大多数在 yml 中并不出现，它们靠
`@Value` 的默认值活着，测试再用 properties 覆盖。逼着把所有默认值抄进 yml 只会制造第二份真相。

### 2. relaxed binding 两边都归一化，而不是只认 yml 的写法

Spring 接受 `maxAttempts` 与 `max-attempts` 两种写法，字段名 → 键名是 camelCase → kebab-case 的映射。
脚本把 yml 键与代码键**都**做 camelCase → kebab 归一化后比较，所以 yml 里写 `maxRequestBodyBytes`
照样通过（已验证）。反过来只归一化一侧的话，`@ConfigurationProperties` 的字段永远对不上。

### 3. 空集守卫：扫不到就直接失败

沿用 ADR 0142 的教训：正则被写坏时最可能的结局是**全过**。所以

- yml 里一个 `yichen.*` 叶子键都没解析到 → FAIL；
- Java 侧一个读取点都没解析到 → FAIL。

两条都已实测触发。`startswith("yichen.")` 带点号是有意的：把根键改成 `yichenX` 后，kebab 化会得到
`yichen-x.…`，带点号才能正确判定为「没有 yichen 键」，而不是报 61 个孤儿。

## 不做什么

1. 不查反向（见决策 1）。代码引用 yml 没写的键由 `@Value` 默认值兜底，这是设计而非缺陷。
   例外是**没写默认值的占位符**——`${yichen.x}` 缺定义会让应用启动失败，这一窄化的反向校验由
   [ADR 0144](0144-required-placeholder-keys.md) 补在同一个脚本里。
2. 不校验**值的类型与范围**。`yichen.audit.retention.days: 一百八十` 这种只有启动绑定时才炸；
   给 `@ConfigurationProperties` 加 `@Validated` 是另一件事（会改变启动失败的语义），不在本轮。
3. 不校验**单位**。`lock-timeout-ms: 3000` 写成 `3`（当成秒）语法上完全合法，脚本无从判断。
4. 不解析 YAML 语法（不引 PyYAML），只按缩进与 `key: value` 取路径；多行字符串、锚点、列表嵌套都不支持。
   当前 `application.yml` 没有这些写法。
5. 不覆盖 `src/test/resources/application-test.yml`：测试配置随意覆盖，要求它每个键都有读取点没有意义。

## 已知限制

1. **`@ConfigurationProperties` 的层级错误查不出**：判定用「同文件字段名集合」，所以 yml 里写
   `yichen.console.username`（少一层 `admin`）仍会通过——`username` 确实是一个字段名。这是已知的宽松点，
   已验证并如实记录。
2. 只扫 `src/main` 的 Java。`Environment.getProperty("yichen.x")` 这种运行时拼字符串的读取扫不到
   （`grep -rn 'getProperty("yichen'` 当前为 0 处）。
3. 只覆盖 `yichen.` 前缀。`server.*`、`spring.*`、`management.*` 由框架自己解释，脚本不碰。
4. `@ConditionalOnProperty` 只取键名，`havingValue` / `matchIfMissing` 不参与判断。
5. 一个键同时被 `@Value` 和 `@ConfigurationProperties` 读到时脚本不校验两者是否一致（会写进两个地方是
   代码层面的重复，属评审范围）。

## 验证

- 首跑：`python3 scripts/check_config_keys.py` →
  `[OK] 61 个 yml 叶子键全部可溯源：占位符/条件注解 67 个键，@ConfigurationProperties 4 个前缀`。
  **当前没有既存孤儿键**——这是一道防回归门禁，不是修 bug。
- 反向验证六处，四处变红、一处正向、一处如实记为无效：
  1. yml 键拼错：`yichen.refund.lock-timeout-ms` → `lock-timeout` → 报
     `application.yml: yichen.refund.lock-timeout`；
  2. yml 新增没人读的键：`yichen.refund.max-attempts: 3` → 报 `yichen.refund.max-attempts`；
  3. **最有价值的一条**：Java 侧把 `@Value("${yichen.audit.retention.days:180}")` 改成 `...day`（模拟代码
     改名、yml 没跟）→ 报 `application.yml: yichen.audit.retention.days` 没人读——这正是「运维改了 yml
     却没生效」的根因；
  4. 两条空集守卫：把 yml 根键改成 `yichenX:` → `没有解析到任何 yichen.* 叶子键`；把 `JAVA_ROOTS` 指向
     不存在的目录 → `Java 源码里没有解析到任何配置读取点`；
  5. 正向：把 yml 的 `max-request-body-bytes` 改成 `maxRequestBodyBytes` → 仍 `[OK]`，证明 relaxed
     binding 归一化生效；
  6. **无效的一条**（如实记录）：在 `yichen.console` 下加一个 `username: admin`（比真实键
     `yichen.console.admin.username` 少一层）→ 仍 `[OK]`。原因见已知限制 1：字段集合是平铺的，
     `username` 确实是 `ConsoleProperties` 内部类 `Admin` 的字段名。要堵这个口子得做真正的字段树解析
     （区分基本类型叶子与嵌套类），成本与收益不成比例，留作已知限制。
- 首轮还踩了一个自己的坑：`@ConditionalOnProperty` 的参数先被 `(prefix|name|value)="([^"]+)"` 取走了
  引号内的值，再用带引号的正则去二次提取必然为空，导致 4 个开关键被判孤儿（`yichen.dev-endpoints-enabled`、
  `yichen.audit.retention.enabled`、`yichen.rate-limit.enabled`、`yichen.reconciliation.scheduler-enabled`）。
  改成「直接按逗号拆 name 的值」后归零。这条记下来是因为它和 ADR 0142 的 `>>` 是同一个模式：
  **解析器的第一个版本总是漏东西，而且漏得安静**。
