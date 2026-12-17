# 安全审计（M4）

- 审计日期：2026-12-04
- 范围：`yichen-pay-core` / `ledger` / `app` / `adapter-stripe` 代码、Spring 配置与 Docker 部署文件
- 不含：真实 Stripe 账号配置审计、运行环境（主机 / 网络 / K8s）加固
- 补充：M4 原始审计未执行 CVE 扫描；M6-3 已将 Trivy 实际运行镜像扫描接入 CI

## 结论

在「服务置于可信内网或带鉴权的 API 网关之后」的部署假设下，未发现可直接远程利用的高危漏洞。
本次修复了 1 个默认开启的调试端点，其余风险以部署约束与后续项记录。
M6-1 已新增可选 API Key 鉴权，生产配置 `YICHEN_API_KEY` 后业务接口不再匿名开放。
M6-2 已新增可选单实例限流与默认 1 MiB 请求体上限，生产仍需在网关实施全局限流。
M6-3 已新增独立 Actuator 运维密钥，并在 CI 中对实际运行镜像执行 Trivy 漏洞扫描。

## 已修复

### H-1 调试支付端点默认可用

`POST /api/dev/payments/{orderNo}/pay` 只判断是否启用 `fake` 渠道，而 `fake` 是默认渠道，
因此按 README 直接启动后任何能访问 8080 的调用方都能把支付单置为成功。
支付单虽只属于假渠道、不产生真实资金，但演示 / 预发环境的数据可被任意篡改。

修复：新增 `yichen.dev-endpoints-enabled`（默认 `false`），仅当显式为 `true` 且启用 `fake`
渠道时才注册该控制器。`docker-compose.yml` 为本地演示显式设为 `true`，生产必须保持关闭。
验证：关闭时该路径返回 404；开启时端到端脚本 12 项仍全部通过。

### M-3 本地 PostgreSQL 监听范围过大

`docker-compose.yml` 原先将 5432 发布到所有网卡，且使用开发默认口令。
现改为仅绑定 `127.0.0.1`；`app` 的 8080 仍对外发布以支持演示与压测，
生产部署须通过反向代理暴露并修改默认数据库口令。

### M6-3 Actuator 匿名访问与镜像未扫描

`ActuatorSecurityFilter` 使用独立 `YICHEN_ACTUATOR_API_KEY` / `X-Actuator-Key` 保护非健康检查端点，
缺失或错误密钥返回 401；默认空配置仅用于本地兼容，生产必须配置。
CI 的 Docker 任务在构建后使用固定到提交 SHA 的 Trivy Action 扫描实际镜像，存在修复版本的
HIGH / CRITICAL 漏洞会使任务失败，未修复漏洞仅报告。

### L-1 渠道启用使用子串匹配

`yichen.gateways` 原先通过 `contains('fake')` / `contains('stripe')` 判断，配置
`skip-fake`、`fake-old` 等值会误启用对应渠道。现改为按逗号分词后精确匹配
（`ChannelSelection#includes`），仅当存在完全一致的渠道项时注册该渠道 Bean 与调试端点。
验证：`ChannelSelectionTest` 覆盖子串、空白与空配置等场景；app 模块 46 个测试通过。

### L-2 Outbox 事件无保留策略

Webhook 关闭或持续投递时 `outbox_event` 会无限增长。新增 `OutboxCleanupScheduler`，
默认每小时清理一次超过保留天数的事件：SENT 7 天、DEAD 30 天、PENDING 30 天，
分别由 `YICHEN_WEBHOOK_SENT_RETENTION_DAYS` / `YICHEN_WEBHOOK_DEAD_RETENTION_DAYS` /
`YICHEN_WEBHOOK_PENDING_RETENTION_DAYS` 控制，设为 0 可关闭对应状态的清理。
PENDING 纳入保留期后，长期未投递的事件最终会被删除，需要更长可追溯期请调大该值。
验证：`OutboxCleanupIntegrationTest` 覆盖过期清理、近期保留、0 关闭与重复清理幂等。

### L-5 错误响应回显渠道异常信息

`ChannelException` 携带渠道响应原文（如 Stripe 错误体），原先被 `ApiExceptionHandler`
直接返回给调用方。现对外统一返回「支付渠道暂时不可用，请稍后重试」，渠道细节只写入
服务端日志。验证：`ApiExceptionHandlerTest` 断言响应不含渠道名与原始错误字段。
TLS 仍由反向代理终止，见下表保留项。

### L-3 基础镜像使用浮动 tag

`Dockerfile` 的 `maven:3.9-eclipse-temurin-21`、`eclipse-temurin:21-jre` 与
`docker-compose.yml` 的 `postgres:16-alpine` 均已固定到 digest，保证构建与部署可重复。
固定后不会自动获得上游安全更新，需定期重建并同步更新 digest。
验证：本地以固定 digest 构建临时镜像成功；compose `config` 校验通过。

### M-6 控制台会话未加固

登录成功后沿用登录前的会话 ID，未调用 `changeSessionId`，存在会话固定风险；`JSESSIONID`
与 `XSRF-TOKEN` 也未显式声明 `SameSite`，`Secure` 与会话超时完全依赖容器默认值。

修复：登录后先建立会话再 `changeSessionId()`；会话 Cookie 显式 `HttpOnly`、`SameSite=Lax`、
`Secure` 可配（`YICHEN_SESSION_COOKIE_SECURE`，默认关闭以兼容本地 HTTP），超时默认 30 分钟；
CSRF Cookie 使用同一组 `SameSite` / `Secure` 配置，保持 `HttpOnly=false` 供前端读取。
验证：`ConsoleSessionSecurityIntegrationTest` 断言登录后会话 ID 变化、Cookie 含 `HttpOnly` 与
`SameSite=Lax`、本地默认不带 `Secure`。

## 接受 / 待办风险

| 编号 | 等级 | 风险 | 处理建议 |
|---|---|---|---|
| M-1 | 中 | 未配置密钥时业务 API（支付、退款、对账）无认证 | M6 已提供可选 `YICHEN_API_KEY` / `X-API-Key`；生产必须启用，仍建议网关鉴权与来源 IP 限制 |
| M-2 | 中 | 未开启限流时业务接口可被刷单 | M6 已提供单实例限流与默认 1 MiB 请求体上限（含 chunked）；生产开启限流，并在网关配置全局限流与更早的大小限制 |
| M-4 | 中 | 未配置运维密钥时 Actuator 指标端点无鉴权 | M6 已提供独立 `YICHEN_ACTUATOR_API_KEY`；生产必须配置，并建议仅内网暴露管理端点 |
| M-5 | 中 | 控制台登录可被无限次尝试密码（BCrypt 计算也会被放大） | 已提供按来源 IP 的失败次数限制（默认 10 次 / 5 分钟，超限 429）；多实例与代理后仍需网关按真实 IP 限流 |
| L-3 | 低 | 固定 digest 后不会自动获取基础镜像安全更新 | 定期重建并同步更新 digest；CI 镜像扫描仍会拦截已知漏洞 |
| L-5 | 低 | 无 TLS，明文 HTTP 暴露 | 由反向代理 / 网关终止 TLS；错误响应脱敏已完成，见上方「已修复」 |

## 已验证的良好实践

- SQL 全部使用 `JdbcClient` 命名参数，无字符串拼接（`Jdbc*Repository`）
- Stripe Webhook：HMAC-SHA256 + 时间戳窗口 + `MessageDigest.isEqual` 常量时间比较
- 出站 Webhook：事件先入 Outbox，`secret` 缺失时拒绝发送未签名事件，失败指数退避
- 金额与币种在 `Money` 值对象校验非负；退款有余额校验与乐观锁，禁止超退
- 容器以非 root 用户（uid 1001）运行，镜像与 compose 中不写入真实密钥
- `/actuator/health` 使用 `show-details: never`，不暴露数据库连接细节
- 幂等键由数据库唯一索引兜底，回调与退款重复通知幂等
- 商户 API Key 鉴权同时校验密钥状态、过期时间与商户状态：停用商户返回 403，过期密钥返回 401
  且不进入业务逻辑；密钥支持轮换，旧密钥立即失效
- 密钥生命周期按角色收敛：签发仅平台管理员，商户用户只能查看、轮换与吊销本商户密钥，
  跨商户操作返回 404，全部动作写入审计

## 复现方式

```bash
# 403 级验证：关闭调试端点后该路径不存在
YICHEN_DEV_ENDPOINTS_ENABLED=false mvn -pl yichen-pay-app spring-boot:run
curl -i -X POST localhost:8080/api/dev/payments/PO-xxx/pay   # 期望 404

# Actuator 鉴权验证（需先启动应用）
curl -i localhost:8080/actuator/prometheus                         # 配置运维密钥后期望 401
curl -i localhost:8080/actuator/prometheus -H 'X-Actuator-Key: ...' # 期望 200

# 本地镜像扫描（需安装 Trivy；CI 已自动执行）
docker build -t yichen-pay:ci .
trivy image --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 yichen-pay:ci
```
