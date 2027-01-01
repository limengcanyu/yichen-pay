# ADR 0247：安全审计报告里的默认值必须与 application.yml 保持一致

## 背景

`docs/security-audit.md` 是部署与安全评审的入口文档，正文、已修复项与待办风险表里复述着多组
安全默认值：

- 结论与 M-2：请求体默认 1 MiB 上限（两处）；
- H-1：`yichen.dev-endpoints-enabled` 默认 `false`；
- L-2：Outbox 默认每小时清理一次，SENT 7 天 / DEAD 30 天 / PENDING 30 天；
- M-6：会话 `Secure` 默认关闭、超时默认 30 分钟；
- M-5：控制台登录失败默认 10 次 / 5 分钟。

这些值都来自 `application.yml` 的占位符默认值，却没有任何构建比对它们：`check_config_defaults.py`
（ADR 0201）只守注解 ↔ yml 与 `docs/operations.md` 配置参考表，`check_readme_examples.py` R6
（ADR 0245）只守 README 使用章节，`check_image_coordinates.py` R5（ADR 0242）只守本报告的镜像 tag。
改 yml 默认值（例如把登录失败上限从 10 改成 20、把会话超时从 30m 改成 15m）后，CI 全绿但审计
报告仍写旧值，安全评审按过时口径判断暴露面。

## 决策

**在既有第 44 个脚本 `check_config_defaults.py` 扩展 R7，不新增脚本（总数仍 79）。**

- **调试端点**：审计 `` `yichen.dev-endpoints-enabled`（默认 `false`） `` 捕获的布尔值 == yml 默认值；
- **请求体上限**：审计全部「默认 N MiB」声明（当前 2 处，至少 2 处）按 `N × 1024 × 1024` 换算
  字节 == `yichen.security.max-request-body-bytes`，支持 `1 MiB` 与 `1.0 MiB` 等价写法；
- **Outbox 保留**：审计「默认每小时清理一次超过保留天数的事件：SENT N 天、DEAD N 天、PENDING N 天」
  中「每小时」== `yichen.webhook.cleanup-interval-ms` 为 3600000ms；三个天数分别 ==
  `yichen.webhook.sent-retention-days` / `dead-retention-days` / `pending-retention-days`；
- **控制台会话**：审计「`YICHEN_SESSION_COOKIE_SECURE`，默认关闭/开启」映射为 `false` / `true` ==
  `server.servlet.session.cookie.secure`；「超时默认 N 分钟」按秒比较 ==
  `server.servlet.session.timeout`（`30m` 与 `1800s` 等价）；
- **登录失败限制**：审计「默认 N 次 / M 分钟，超限 429」的 N ==
  `yichen.console-login-limit.max-failures`，M × 60 == `window-seconds`；
- **锚点与自证下限（ADR 0165）**：单值锚点各恰好命中 1 次；MiB 声明至少 2 处；共核对默认值
  ≥ 11 处（1 + 2 + 4 + 2 + 2）。锚点 0 处或多处、审计文件缺失、MiB 声明不足或总事实低于下限
  退出码 2；值不一致退出码 1。

R1–R6 的判定与退出码保持不变。R7 的结论并入脚本原有的 `[OK] 配置键三方一致：…` 输出行末尾
（仍以 `（ADR 0201）` 收尾），并同步更新 `docs/operations.md` 里引用的整段输出；这样
`check_ops_doc_outputs.py` R4 的整段比对不需要放宽。

## 首跑实测

扩展后实跑零既有漂移：

```
[OK] 配置键三方一致：yml 87 个 yichen 键（共 102 个叶子）都有代码读、注解默认值与 yml 默认值逐键相同；注解 63 个键全部在 yml 有定义；配置参考表 87 行与 yml 双向咬合；安全审计报告 11 处默认值与 yml 一致，见 ADR 0247（ADR 0201）
```

共核对 1 处调试端点 + 2 处请求体 MiB + 4 处 Outbox（清理间隔 + 三个状态保留天数）+ 2 处会话
（Secure + 超时）+ 2 处登录失败限制 = 11 处默认值。

## 反向验证

`/tmp/m199_rev.py`，23 段检查全部通过（基线 + V1–V20 变异 + P1–P2 正对照 + 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0：`安全审计报告 11 处默认值与 yml 一致` |
| V1 | 审计调试端点默认 `false` 改 `true` | exit 1：审计写 `true`，yml 是 `false` |
| V2 | yml `dev-endpoints-enabled` 默认改 `true` | exit 1：R7 与既有 R2 / R4 同时报红 |
| V3 | 审计结论 1 MiB 改 2 MiB | exit 1：审计写请求体默认 2 MiB |
| V4 | yml `max-request-body-bytes` 改 2097152 | exit 1：R7 与既有 R2 报红 |
| V5 | 审计 SENT 7 天改 8 天 | exit 1：审计写 SENT 保留 8 天 |
| V6 | 审计 DEAD 30 天改 31 天 | exit 1：审计写 DEAD 保留 31 天 |
| V7 | 审计 PENDING 30 天改 0 天 | exit 1：审计写 PENDING 保留 0 天 |
| V8 | yml SENT 保留天数改 8 | exit 1：R7 与既有 R4 报红 |
| V9 | yml 清理间隔 3600000 改 7200000 | exit 1：R7 与既有 R2 报红 |
| V10 | 审计「默认每小时清理」改成「每两小时清理」 | exit 2：Outbox 锚点 0 处 |
| V11 | 审计会话 Secure 默认关闭改开启 | exit 1：审计写默认开启，yml 是 `false` |
| V12 | yml `server.servlet.session.cookie.secure` 改 `true` | exit 1：审计写默认关闭，yml 是 `true` |
| V13 | 审计会话超时 30 分钟改 31 分钟 | exit 1：审计写 31 分钟，yml 是 `30m` |
| V14 | yml 会话超时 `30m` 改 `45m` | exit 1：审计写 30 分钟，yml 是 `45m` |
| V15 | 审计登录失败 10 次改 11 次 | exit 1：审计写 11 次，yml 是 `10` |
| V16 | 审计登录窗口 5 分钟改 6 分钟 | exit 1：审计窗口写 6 分钟，yml 是 `300` |
| V17 | yml 登录失败上限 10 改 11 | exit 1：R7 与既有 R2 报红 |
| V18 | yml 登录窗口 300 改 600 | exit 1：R7 与既有 R2 报红 |
| V19 | 删掉审计 M-2 的第二处「默认 1 MiB」声明 | exit 2：MiB 声明只到 1 处 |
| V20 | 审计追加第二条「超时默认 30 分钟」 | exit 2：超时锚点 2 处 |
| P1 | 正对照：yml 会话超时 `30m` 改等价 `1800s` | exit 0（不误报） |
| P2 | 正对照：审计两处 `1 MiB` 改等价 `1.0 MiB` | exit 0（不误报） |

## 关键取舍

- **扩展配置脚本而不是新建第 80 个脚本**：`check_config_defaults.py` 已经解析 `application.yml`
  的叶子与有效默认值、并负责配置默认值的文档面；加 R7 不改变 CI 接线（console job 已有该步骤）。
- **只守有数字 / 布尔承诺的现行口径**：审计里「app 模块 46 个测试」「端到端脚本 12 项」这类
  历史验证数字不追改；「默认空配置仅用于本地兼容」不强行映射成配置值；`SameSite=Lax` /
  `HttpOnly` 的会话 Cookie 文案本轮不纳入，避免一次把整篇审计报告全部句式绑死。
- **11 处事实按锚点计数并设下限**：两个 MiB 声明都核对（结论与风险表都写 1 MiB），少一处说明
  审计文案被改写、守卫不能默默少看一条；单值锚点要求恰好 1 次，复制出第二句直接按解析退化处理。
- **输出行保持原格式**：`check_ops_doc_outputs.py` R4 把 operations 引用的 `[OK]` 整段与实跑输出
  压平比对，R7 摘要并入同一行并以原 `（ADR 0201）` 收尾，避免改动 M169 的比对口径。

## 已知限制

- 只覆盖 `docs/security-audit.md` 五组 11 处默认值；报告里其它部署假设句（TLS 由反向代理终止、
  生产必须配置 API Key 等）不做语义校验；
- 会话 Cookie 的 `SameSite=Lax` / `HttpOnly=true`、CSRF Cookie `HttpOnly=false` 与
  `YICHEN_SESSION_COOKIE_SAME_SITE` 未纳入，若改 `.cookie.same-site` 报告不会报红；
- 登录失败限制的 `enabled` 默认值与 `max-clients` 未在审计报告出现，不纳入；
- 锚点依赖现有中文句式（如「默认 N 次 / M 分钟，超限 429」），若报告改写措辞需要同步扩展正则。

## 影响

- 修改文件：`scripts/check_config_defaults.py`（R7 + 解析辅助 + 自证下限 + 输出）、
  `docs/operations.md`（R7 判定表、ADR 0247 小节、引用输出同步）、
  `docs/adr/0247-security-audit-defaults.md`、`docs/adr/index.md`、`AGENTS.md`、
  `README.md` Roadmap、`CHANGELOG.md`；
- 不新增校验脚本，总数仍 79；不改变应用运行时行为；CI `console` job 既有
  `check_config_defaults.py` 步骤自动执行 R7。
