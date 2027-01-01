# ADR 0249：会话 Cookie 加固声明必须与 yml 和 CSRF 装配保持一致

## 背景

`docs/security-audit.md` 的 M-6「控制台会话未加固」记录着修复后的事实：会话 Cookie 显式
`HttpOnly`、`SameSite=Lax`、`Secure` 可配（`YICHEN_SESSION_COOKIE_SECURE`，默认关闭），超时默认
30 分钟；CSRF Cookie 使用同一组 `SameSite` / `Secure` 配置，保持 `HttpOnly=false` 供前端读取。

这些声明分别落在两处实现：

- `application.yml` 的 `server.servlet.session.cookie`：`http-only: true`、`same-site` 的默认
  `Lax`、`secure` 的默认 `false`；
- `ConsoleSecurityConfig`：`@Value("${server.servlet.session.cookie.same-site:Lax}")` 与
  `@Value("${server.servlet.session.cookie.secure:false}")` 两个注入默认值、
  `CookieCsrfTokenRepository.withHttpOnlyFalse()`，以及 `csrfTokenRepository(cookieSameSite,
  cookieSecure)` → `cookie.sameSite(cookieSameSite).secure(cookieSecure).path("/")` 这组复用装配。

ADR 0247（M199）的 R7 只核对安全审计报告里的 `Secure` 默认关闭与超时 30 分钟，`HttpOnly`、
`SameSite=Lax` 与 CSRF 装配无人比对；而且这两组键是 `server.servlet.session.*` 而不是
`yichen.*`，R2 的「注解默认值 == yml 默认值」也看不到它们。改 yml 的 `http-only` / `same-site`、
改 `@Value` 默认值，或把 CSRF 的 `sameSite` / `secure` 装配拆掉后，审计报告仍写着加固完成，
所有静态守卫保持绿色。

## 决策

**在既有第 44 个脚本 `check_config_defaults.py` 扩展 R8，不新增脚本（总数仍 79）。**

- **R8a 会话 Cookie HttpOnly**：`docs/security-audit.md` 锚点「会话 Cookie 显式 `HttpOnly`、
  `SameSite=(Lax|Strict|None)`」恰好 1 处；`server.servlet.session.cookie.http-only` 必须为 `true`；
- **R8b 会话 Cookie SameSite**：审计锚点捕获的 SameSite 取值必须等于
  `server.servlet.session.cookie.same-site` 的 yml 有效默认值；
- **R8c `@Value` SameSite 默认值**：`ConsoleSecurityConfig` 的
  `@Value("${server.servlet.session.cookie.same-site:...}") String cookieSameSite` 恰好 1 处，
  注解默认值等于 yml 有效默认值；
- **R8d `@Value` Secure 默认值**：`@Value("${server.servlet.session.cookie.secure:...}") boolean
  cookieSecure` 恰好 1 处，注解默认值等于 yml 默认值；
- **R8e CSRF HttpOnly=false**：审计锚点「CSRF Cookie 使用同一组 `SameSite` / `Secure` 配置，保持
  `HttpOnly=(true|false)`」恰好 1 处且必须为 `false`；`ConsoleSecurityConfig` 中
  `CookieCsrfTokenRepository.withHttpOnlyFalse()` 恰好 1 处；
- **R8f CSRF 复用同一组配置**：`csrfTokenRepository(cookieSameSite, cookieSecure)` 与
  `cookie.sameSite(cookieSameSite).secure(cookieSecure).path("/")` 各恰好 1 处；
- **R8g 自证下限（ADR 0165）**：共核对 ≥ 6 处（R8a–R8f）。任一锚点 0 处或多处、来源文件缺失 /
  解析不到、低于下限退出码 2；值不一致退出码 1。

`SameSite` 取值不写死在 `Lax`：审计、yml 默认值、`@Value` 默认值三处同时改成 `Strict` 或 `None`
仍通过，避免把部署策略（跨站用 `None` + `Secure`）误判成漂移。R8 摘要并入原 `[OK]` 行，
`docs/operations.md` 引用的整段输出同步更新。

## 首跑实测

扩展后实跑零既有漂移，共 6 处一致：

```
[OK] 配置键三方一致：yml 87 个 yichen 键（共 102 个叶子）都有代码读、注解默认值与 yml 默认值逐键相同；
     注解 63 个键全部在 yml 有定义；配置参考表 87 行与 yml 双向咬合；安全审计报告 11 处默认值与 yml 一致、
     会话 Cookie 加固 6 处一致，见 ADR 0247 / ADR 0249（ADR 0201）
```

## 反向验证

`/tmp/m201_rev.py`，19 段检查全部通过（基线 + V1–V10 变异 + D1–D5 重复锚点 + P1–P2 正对照 + 复位）：

| 组 | 变异 / 正对照 | 期望 |
|---|---|---|
| V0 | 基线 | exit 0：`会话 Cookie 加固 6 处一致` |
| V1 | yml `http-only: true` → `false` | exit 1：R8 报 HttpOnly 不一致 |
| V2 | yml `same-site` 默认 `Lax` → `Strict` | exit 1：R8 报 SameSite 不一致 |
| V3 | yml `secure` 默认 `false` → `true` | exit 1：R8（及 R7）报 Secure 不一致 |
| V4 | 审计报告 `SameSite=Lax` → `SameSite=Strict` | exit 1：R8 报 SameSite 不一致 |
| V5 | 审计报告 CSRF `HttpOnly=false` → `HttpOnly=true` | exit 1：R8 报 CSRF HttpOnly 不一致 |
| V6 | `@Value` same-site 默认 `Lax` → `Strict` | exit 1：R8 报注解默认与 yml 不一致 |
| V7 | `@Value` secure 默认 `false` → `true` | exit 1：R8 报注解默认与 yml 不一致 |
| V8 | `withHttpOnlyFalse()` 改 `withHttpOnlyTrue()` | exit 2：代码锚点缺失 |
| V9 | 删掉 `csrfTokenRepository(cookieSameSite, cookieSecure)` 调用 | exit 2：装配锚点缺失 |
| V10 | 删掉 `cookie.sameSite(cookieSameSite).secure(cookieSecure).path("/")` | exit 2：Customizer 锚点缺失 |
| D1 | 审计报告会话 Cookie 锚点重复一次 | exit 2：锚点应恰好 1 处 |
| D2 | 审计报告 CSRF 锚点重复一次 | exit 2：锚点应恰好 1 处 |
| D3 | 代码 `withHttpOnlyFalse()` 重复一次 | exit 2：锚点应恰好 1 处 |
| D4 | 代码 `@Value` same-site 注入重复一次 | exit 2：锚点应恰好 1 处 |
| D5 | 代码 CookieCustomizer 链重复一次 | exit 2：锚点应恰好 1 处 |
| P1 | 审计 / yml / `@Value` 三处 `Lax` → `Strict` | exit 0：三处一致即通过 |
| P2 | 三处 `Lax` → `None`（跨站配置） | exit 0：三处一致即通过 |
| V11 | 复位后基线 | exit 0：6 处一致 |

## 关键取舍

- **不新增脚本**：R7 已经在读 `docs/security-audit.md` 与 `application.yml`，R8 复用同一份审计
  文案与 yml 叶子解析，只多读一个 `ConsoleSecurityConfig.java`；不增加 CI 脚本总数。
- **不把 SameSite 写死为 `Lax`**：审计声明的值与 yml / 注解默认值三方互证，而不是脚本里再抄一份
  `Lax`。允许 `Lax` / `Strict` / `None` 三种合法取值。
- **只守审计报告写出来的三件事**：不反推 `Secure` 是否开启（R7 已守默认关闭），不把
  `changeSessionId()` 这类一次性行为补成文档断言；`ConsoleSessionSecurityIntegrationTest` 仍是
  运行时行为（Cookie 实际响应头）的唯一证据，R8 只守静态配置与装配。
- **摘要并入原 `[OK]` 行**：`check_ops_doc_outputs.py` 的 R4 按整段比对
  `check_config_defaults.py` 的输出，新增行会破坏原引用段；并入原句并同步文档引用即可。

## 已知限制

- 只校验 `ConsoleSecurityConfig` 的两处 `@Value` 语法与装配链，不解析 Spring 条件装配或
  profile 覆盖；如果将来把注入拆到别的配置类，锚点会先红，需要在新位置补锚点。
- `server.servlet.session.cookie` 下其余属性（`path`、`domain`、`max-age`）与
  `changeSessionId()` 不在本轮守卫范围。
- 静态脚本不代替运行时 `ConsoleSessionSecurityIntegrationTest` 的响应头断言。

## 影响

- `scripts/check_config_defaults.py`：新增 R8 六项与 `MIN_SESSION_COOKIE_FACTS = 6`，失败输出
  区分为解析失效 exit 2 / 值不一致 exit 1。
- `docs/operations.md`：更新八段判定表、`check_config_defaults.py` 实跑输出引用与新增 R8 说明节。
- `docs/adr/index.md`、`AGENTS.md`、`README.md`、`CHANGELOG.md`：登记 M201 / ADR 0249。
