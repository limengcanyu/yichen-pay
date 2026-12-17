# 0028 控制台会话加固：Cookie 属性与登录后换发会话 ID

## 状态

已接受（P2 安全加固）

## 背景

控制台使用会话 Cookie + CSRF 双保护，但会话层仍是框架默认值：

- `JSESSIONID` 没有 `SameSite` 与 `Secure` 属性声明，跨站请求与会话明文传输缺少兜底
- 登录成功后沿用登录前的会话 ID，未调用 `changeSessionId`，存在会话固定（session fixation）风险
- CSRF 的 `XSRF-TOKEN` Cookie 同样没有显式声明 `SameSite`
- 会话超时未配置，依赖容器默认值，运维无法按环境调整

## 决策

1. 登录成功后先 `getSession(true)` 再 `changeSessionId()`，再保存安全上下文；登出保持失效会话
2. 会话 Cookie 通过配置显式声明：
   - `SameSite=Lax`（控制台与接口同站，Lax 已能阻挡跨站表单提交；
     若前后端跨站部署可改为 `None`，此时必须同时开启 `Secure`）
   - `HttpOnly=true`，禁止脚本读取
   - `Secure` 默认关闭以兼容本地 HTTP，生产通过 `YICHEN_SESSION_COOKIE_SECURE=true` 开启
   - 会话超时默认 30 分钟，可用 `YICHEN_SESSION_TIMEOUT` 调整
3. `XSRF-TOKEN` 通过 `CookieCsrfTokenRepository` 的 cookie customizer 显式设置 `SameSite` 与
   `Secure`，与会话 Cookie 使用同一组配置，保持 `HttpOnly=false` 供前端读取
4. 不改用 JWT 或无状态会话，维持现有会话模型与 CSRF 方案

## 后果

- 会话固定攻击面消除：登录后旧会话 ID 立即失效
- 本地 HTTP 下 `Secure` 默认关闭，生产必须显式开启，否则 Cookie 仍可能以明文回传
- 跨站前端部署需要同时调整 `YICHEN_SESSION_COOKIE_SAME_SITE=None` 与
  `YICHEN_SESSION_COOKIE_SECURE=true`，否则浏览器不会发送 Cookie
- 会话 ID 换发后，登录响应会下发新的 `Set-Cookie`，前端只需照常携带 Cookie，无需改动
- 未引入 CSRF token 轮换或双提交等更重方案，当前 Cookie 方案已由 Spring Security 校验
