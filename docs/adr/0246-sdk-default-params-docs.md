# ADR 0246：SDK 默认参数必须与 Javadoc 和文档保持一致

## 背景

`YichenPayClient.Builder` 的三个默认参数只在字段初始化里定义一次，但同一组值又被手抄到了
三个可见位置：

- Builder 字段 Javadoc：请求超时默认 10 秒、最大重试次数默认 2 次、退避基数默认 200 毫秒；
- `docs/sdk.md`「重试与错误」：`maxRetries`（默认 2）、退避为 `200ms × 次数`；
- `README.md` SDK 概览：网络异常与 5xx 默认重试 2 次。

改字段初始化（例如把默认重试次数从 2 调到 3，或把退避基数从 200ms 调到 500ms）后，编译器
不会报错，现有测试也不用默认值（测试显式 `.maxRetries(...)` / `.retryBackoff(Duration.ofMillis(1))`），
`check_sdk_protocol.py` 只守端点与协议字面量（ADR 0183），结果实际行为变了 但文档 / Javadoc 仍写旧值。

## 决策

**在既有第 28 个脚本 `check_sdk_protocol.py` 扩展 R4，不新增脚本（总数仍 79）。**

- **Builder 字段 ↔ Javadoc**：从 `YichenPayClient.java` 各恰好抽 1 处字段初始化与同字段 Javadoc：
  - `requestTimeout = Duration.ofSeconds(10)` ↔ 「单次请求超时，默认 10 秒」；
  - `maxRetries = 2` ↔ 「最大重试次数，默认 2 次」；
  - `retryBackoff = Duration.ofMillis(200)` ↔ 「重试退避基数，默认 200 毫秒」；
  - Duration 统一换算为毫秒比较，支持 `Duration.ofSeconds` / `Duration.ofMillis` 等价写法；
- **docs/sdk.md ↔ 代码**：`按 `maxRetries`（默认 N）` 的 N 等于字段初始化；`退避为 `N ms × 次数``
  的毫秒数等于字段初始化；
- **README ↔ 代码**：「网络异常与 5xx 默认重试 N 次」的 N 等于 `maxRetries` 字段初始化；
- **自证下限（ADR 0165）**：Builder 默认字段 ≥ 3、文档默认声明 ≥ 3；任一锚点 0 处或多处、
  代码字段解析不到、文档缺失都算解析口径失效，退出码 2；值不一致退出码 1。

每个默认值锚点必须恰好命中 1 次：0 次表示文档句式被改写（守卫已失明），2 次表示复制粘贴出
第二事实。`requestTimeout` 目前只在 Javadoc 中声明默认值，`docs/sdk.md` / README 没有该承诺，
不强行补文案；`docs/sdk.md` 的 Webhook 示例 `Duration.ofMinutes(5)` 是调用方传入的示例参数，
不是 SDK 默认值，不纳入本轮。

## 首跑实测

扩展后实跑零既有漂移：

```
[OK] SDK 与后端协议常量两侧一致：3 处 execute 调用、3 个端点全部命中契约（契约 136 个操作）；3 组字面量对逐组相等（API Key 头名 / Webhook 签名前缀 / HMAC 算法），两侧均真实抽到
  SDK 默认参数一致：requestTimeout 10000ms / maxRetries 2 次 / retryBackoff 200ms（Builder 字段初始化、Javadoc、docs/sdk.md、README.md 四处均一致）
```

共核对 3 个 Builder 字段初始化、3 条 Javadoc 默认值、2 条 `docs/sdk.md` 声明、1 条 README 声明（9 处）。

## 反向验证

`/tmp/m198_rev.py`，19 段检查全部通过（基线 + V1–V14 变异 + P1–P4 正对照 + 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0：`SDK 默认参数一致` |
| V1 | Builder `maxRetries` 改 3 | exit 1：字段初始化 3 与 Javadoc 2 不一致 |
| V2 | Javadoc 最大重试次数改 3 | exit 1：Javadoc 写默认 3 次 |
| V3 | docs/sdk.md `maxRetries` 默认改 3 | exit 1：文档写默认 3 |
| V4 | README 默认重试改 3 次 | exit 1：README 写 3 次 |
| V5 | docs/sdk.md 退避基数改 300ms | exit 1：文档写退避 300ms |
| V6 | Builder `retryBackoff` 改 300ms | exit 1：字段初始化 300ms 与 Javadoc 200ms 不一致 |
| V7 | Javadoc 退避基数改 300 毫秒 | exit 1：Javadoc 写默认 300 毫秒 |
| V8 | Builder `requestTimeout` 改 20 秒 | exit 1：字段初始化 20000 与 Javadoc 10000 不一致 |
| V9 | Javadoc 请求超时改 20 秒 | exit 1：Javadoc 写默认 20 秒 |
| V10 | docs/sdk.md 重试锚点句式改掉 | exit 2：锚点 0 处，解析口径失效 |
| V11 | README 重试锚点句式改掉 | exit 2：锚点 0 处，解析口径失效 |
| V12 | Builder 删 `maxRetries` 字段初始化 | exit 2：字段锚点 0 处 + 字段下限不足 |
| V13 | Builder 删请求超时 Javadoc 锚点 | exit 2：Javadoc 锚点 0 处 |
| V14 | docs/sdk.md 复制一条退避声明 | exit 2：退避锚点 2 处 |
| P1 | 正对照：四处同步把 `maxRetries` 改成 3 | exit 0 |
| P2 | 正对照：代码 / Javadoc / docs/sdk.md 同步把退避改成 400ms | exit 0 |
| P3 | 正对照：代码 / Javadoc 同步把请求超时改成 20 秒 | exit 0 |
| P4 | 正对照：`Duration.ofSeconds(10)` 改等价 `Duration.ofMillis(10000)` | exit 0（不误报） |

## 关键取舍

- **扩展协议脚本而不是新增第 80 个脚本**：`check_sdk_protocol.py` 已在 console job 跑，已经读
  `YichenPayClient.java` 与 `docs/openapi.yaml`，加上 `docs/sdk.md` 与 README 即可，不改变 CI 接线；
- **Duration 统一换算毫秒**：避免 `Duration.ofSeconds(10)` 与 `Duration.ofMillis(10000)` 被当成
  两个值，也为未来改字段单位留出正对照；
- **只守文档已写出的承诺**：`requestTimeout` 只有 Javadoc 声明，不为此新增 `docs/sdk.md` 文案；
  Webhook 示例的 5 分钟是调用方参数，不冒充默认值；
- **锚点必须恰好 1 次**：句式改动或复制粘贴都让守卫失明 / 重复计数，按解析口径失效退出 2，
  逼开发者显式更新守卫而不是默默放过。

## 已知限制

- 只覆盖 SDK 侧三个 `Builder` 默认参数；`YichenPayClient` 的其他编译期常量与 Javadoc 不在本轮；
- Stripe 适配器 `Duration.ofSeconds(300)` ↔ README「超过 5 分钟的通知会被拒绝」仍未纳入守卫；
- `docs/sdk.md` 只认现有两句固定句式；若改成表格或中英文混排，需要同步扩展正则；
- `requestTimeout` 若将来写进 `docs/sdk.md` / README，需要在本脚本新增对应声明锚点并提高
  `MIN_DOC_DEFAULT_CLAIMS` 下限。

## 影响

- 修改文件：`scripts/check_sdk_protocol.py`（R4 + 解析辅助 + 自证下限 + 输出）、
  `docs/adr/0246-sdk-default-params-docs.md`、`docs/adr/index.md`、`docs/operations.md`、
  `AGENTS.md`、`README.md` Roadmap、`CHANGELOG.md`；
- 不新增校验脚本，总数仍 79；不改变 SDK 运行时行为；CI `console` job 既有
  `check_sdk_protocol.py` 步骤自动执行 R4。
