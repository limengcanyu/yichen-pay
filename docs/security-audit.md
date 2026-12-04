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

## 接受 / 待办风险

| 编号 | 等级 | 风险 | 处理建议 |
|---|---|---|---|
| M-1 | 中 | 未配置密钥时业务 API（支付、退款、对账）无认证 | M6 已提供可选 `YICHEN_API_KEY` / `X-API-Key`；生产必须启用，仍建议网关鉴权与来源 IP 限制 |
| M-2 | 中 | 未开启限流时业务接口可被刷单 | M6 已提供单实例限流与默认 1 MiB 请求体上限（含 chunked）；生产开启限流，并在网关配置全局限流与更早的大小限制 |
| M-4 | 中 | 未配置运维密钥时 Actuator 指标端点无鉴权 | M6 已提供独立 `YICHEN_ACTUATOR_API_KEY`；生产必须配置，并建议仅内网暴露管理端点 |
| L-1 | 低 | 渠道启用判断使用子串匹配 `contains('fake')` / `contains('stripe')` | 改为按逗号分词精确匹配，避免配置拼写异常时误启用渠道 |
| L-2 | 低 | Webhook 关闭时 Outbox 事件长期停留在 `PENDING`，无保留策略 | 增加归档 / 清理任务；压测数据可用 `docker compose down -v` 重置 |
| L-3 | 低 | 基础镜像使用浮动 tag（`maven:3.9`、`eclipse-temurin:21`、`postgres:16-alpine`） | 生产固定到 digest，并定期重建 |
| L-5 | 低 | 无 TLS；错误响应会回显渠道异常信息 | 反向代理终止 TLS；对外错误信息做脱敏 |

## 已验证的良好实践

- SQL 全部使用 `JdbcClient` 命名参数，无字符串拼接（`Jdbc*Repository`）
- Stripe Webhook：HMAC-SHA256 + 时间戳窗口 + `MessageDigest.isEqual` 常量时间比较
- 出站 Webhook：事件先入 Outbox，`secret` 缺失时拒绝发送未签名事件，失败指数退避
- 金额与币种在 `Money` 值对象校验非负；退款有余额校验与乐观锁，禁止超退
- 容器以非 root 用户（uid 1001）运行，镜像与 compose 中不写入真实密钥
- `/actuator/health` 使用 `show-details: never`，不暴露数据库连接细节
- 幂等键由数据库唯一索引兜底，回调与退款重复通知幂等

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
