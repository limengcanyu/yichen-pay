# ADR 0233：Webhook 签名服务端与 SDK 必须用跨模块测试锁定互通

- 状态：已采纳
- 日期：2027-01-01
- 里程碑：M185
- 相关：ADR 0183（SDK 协议常量）、ADR 0184（SDK 数据模型）、ADR 0165（防空真）

## 背景

服务端签发 Webhook 时由 `WebhookSigner` 计算签名，接入方用 SDK 的 `WebhookSignatureVerifier`
校验。两侧各自实现同一套规则：

```
v1 = hex(HMAC-SHA256(secret, timestamp + "." + body))
```

`check_sdk_protocol.py`（ADR 0183）只比对了端点头名、API Key 头名、`v1=` 前缀与 HMAC 算法名，
不比对签名原文的拼接方式；ADR 0183 当时也明确把「签名互通的跨模块行为测试」留给后续一期。

既有测试两侧各自封闭：

- `WebhookSignerTest` 只调用服务端 `signer.sign` 比对已知向量；
- `WebhookSignatureVerifierTest` 的合法签名全部用 SDK 自己的 `sign()` 生成，再交给 SDK 自己的
  `verify()`。

于是只要有一侧改动了签名原文（例如把 `.` 改成 `:` 或 `\n`），两个模块的单测仍然全绿，
静态守卫也不看拼接串，但真实回调的验签会全部失败；接收方通常只记一条日志或直接丢弃，
等于悄悄关掉防重放与防伪造。已有一处 `WebhookIntegrationTest` 只断言服务端投递头等于
`signer.sign(...)`，验签侧仍由服务端自己模拟，不是 SDK 的真实验签器。

## 决策

不新增生产代码，只新增跨模块行为测试 `yichen-pay-app/src/test/java/io/github/rock/yichen/pay/app/webhook/WebhookSignatureInteropTest.java`：

- **依赖**：给 `yichen-pay-app` 增加 `yichen-pay-sdk` 的 `test` 作用域依赖。模块依赖守卫
  （ADR 0220）只统计非 test 内依赖，README 模块依赖表不变；Maven reactor 自动把 SDK 排在 app
  之前，SDK 本身不依赖 app 或 Spring，`-pl yichen-pay-sdk test` 仍可独立运行；
- **测试位置在 app 侧**：app 是签名生产方，已有 `webhook` 测试包；测试直接使用真实
  `WebhookSigner` 与真实 `WebhookSignatureVerifier`，不需要 Spring 上下文、数据库或网络；
- **四个用例**：
  1. 服务端 `signer.sign` 的输出拼成 `v1=<签名>` 后通过 SDK `verify`，且签名逐字等于共享已知向量；
  2. 服务端与 SDK 对同一密钥、时间戳、报文生成的签名逐字相等，且都等于共享已知向量；
  3. 用服务端签名后篡改报文，SDK 以「签名校验失败」拒绝；
  4. 服务端签名超出 5 分钟时间窗，SDK 以「签名已过期」拒绝。
- **共享已知向量**：使用与 `WebhookSignerTest` 相同的 `whsec_test` / `1700000000` / 单行 JSON
  向量。只做「服务端签、SDK 验」会漏掉两侧同步改成另一种拼接方式的情况，已知向量把协议规则
  本身也钉住；
- **与静态守卫互补**：`check_sdk_protocol.py` 继续守字面量与端点契约；本测试守真实调用方向、
  签名原文、编码与时间窗，两类守卫互相独立，任一侧破坏都会变红。

## 首跑实测

新增测试 4 例，`WebhookSignatureInteropTest` 全部通过；`./mvnw verify` 的 app 模块测试数由
692 增加到 696。

## 反向验证

`/tmp/m185_rev.py`，4 段代码变异 + 基线绿 + 复位后绿（6/6）：

| # | 变异 | 期望 |
|---|---|---|
| V1 | 服务端 `WebhookSigner` 拼接 `timestamp + "." + body` 改为 `:` | 互通测试失败 |
| V2 | SDK `WebhookSignatureVerifier` 拼接改为 `:` | 互通测试失败 |
| V3 | 服务端与 SDK 同步改为 `:` | 仍失败（共享已知向量拦住） |
| V4 | SDK `PREFIX` 由 `v1=` 改为 `v2=` | 互通测试失败 |
| BASE | 未变异 | 通过 |
| RESTORE | 全部恢复 | 通过 |

初版反向脚本按裸文本替换 `timestamp + "." + body`，第一次命中了两处 Javadoc 注释、
源码未变导致假绿；改为锚定代码表达式 `(timestamp + "." + body).getBytes` 与
`hmac(secret, timestamp + "." + body)` 后四段全部变红。

## 关键取舍

- **放在 app 而不是 sdk**：SDK 作为对外接入包不应反向依赖应用模块；app 在测试期依赖 SDK
  只影响构建顺序，不把 Spring 或应用代码带进 SDK 的运行时或发布包；
- **只加测试依赖，不改生产代码**：两侧实现已一致，需要的是把真实方向固化为可失败的测试，
  而不是为测试重构签名实现或引入共享模块；
- **固定向量与跨模块验签同时存在**：前者证明「规则没变」，后者证明「两侧对同一输入给出同一结果」，
  少任何一个都有一类漂移能静默通过；
- **不重复测试 SDK 内部多值签名头、过期边界**：那些仍由 `WebhookSignatureVerifierTest` 覆盖，
  本期只补跨模块缺失的互通维度。

## 已知限制

- 不覆盖 `X-Yichen-Signature` 头名：SDK 的 `verify` 接收的是签名头字符串，不含 HTTP 头名常量；
  头名由后端 `WebhookDispatcher`、`WebhookIntegrationTest` 与文档约束；
- 不验证实际 HTTP 投递链路（重试、超时、编码压缩），这部分仍由 `WebhookIntegrationTest` 与
  `e2e.sh` 覆盖；本测试锁定的是签名生产与验签的字节级一致；
- 不覆盖多值签名头（`v0=...,v1=...`）的跨模块行为，SDK 单元测试已覆盖该分支；
- 仍不检查外部调用方是否选对了要传给 `verify` 的请求头与原始报文；接入方集成方式仍以
  `docs/sdk.md` 为准。
