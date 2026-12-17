# 0027 控制台接口按职责拆分控制器

## 状态

已接受（P2 可维护性）

## 背景

`ConsoleController` 已增长到 730 行，同时承担登录会话、支付/退款查询、对账、商户与账号管理、
API Key、Webhook 与审计日志查询六类职责：

- 单类依赖 14 个仓储/服务，构造函数难以阅读，任何一处改动都要重新理解整类
- 文件集中在同一命名空间，新增接口时容易误用其他职责的私有方法（如 `requireMerchant`）
- 评审时无法按业务边界指派与审阅

## 决策

按业务边界拆分为 6 个控制器，统一挂在 `/api/console` 下，路径与 HTTP 方法保持不变：

| 控制器 | 职责 |
|---|---|
| `ConsoleAuthController` | 登录、登出、当前用户、CSRF |
| `ConsolePaymentQueryController` | 支付单列表/详情、退款列表 |
| `ConsoleReconciliationController` | 对账批次、渠道流水、工单、CSV 导出 |
| `ConsoleMerchantController` | 商户、配额、停用、账号、API Key |
| `ConsoleWebhookController` | 商户 Webhook 配置、投递概览/列表/重试 |
| `ConsoleAuditLogController` | 审计日志查询 |

同时抽出两个共享件，避免跨控制器复制：

- `ConsoleAuditRecorder`：尽力而为的审计写入（失败只记日志，不影响主流程）
- `ConsoleSupport`：`tenantScope`、参数校验、分页上限等纯函数

`OpenApiContractTest` 的控制器清单同步为 6 个类，`docs/openapi.yaml` 的路径保持不变，
拆分不改变任何对外契约。

## 后果

- 单个控制器聚焦一类职责，构造函数依赖减少；新增接口时归属明确
- 共享逻辑只留在 `ConsoleSupport` / `ConsoleAuditRecorder`，避免再次膨胀
- 拆分只做移动与提取，不改变鉴权、租户切片、响应结构与状态码；集成测试全部保留
- 未引入基类继承，保持组合式、易读的 Spring MVC 写法
