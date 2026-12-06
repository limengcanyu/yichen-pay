# ADR 0009：M8 控制台认证与多商户隔离

- 状态：已采纳
- 日期：2026-12-05

## 背景

M8 需要给商户提供「看得见数据」的控制台。此前系统只有服务端到服务端的 JSON API，
没有商户实体、用户账号或租户隔离，任何持有 API Key 的调用方都只能逐条查询，无法分页浏览，
也无法区分数据归属。ADR 0004 明确「M5 前不建设多租户与权限体系」，该前提在 M8 不再成立。

## 决策

1. **V7 迁移引入租户模型**
   - 新增 `merchant`，并写入默认商户 `MRC-DEFAULT`；
   - 新增 `app_user`（用户名唯一、BCrypt 口令、角色、可空 `merchant_id`）；
   - `payment_order` 增加 `merchant_id` 外键，存量数据回填为默认商户后置为 `NOT NULL`。

2. **认证与会话**
   - 引入 Spring Security，使用账号密码登录 + `HttpSession` 会话 Cookie；
   - 口令使用 BCrypt；会话固定攻击防护与超时沿用框架默认；
   - 写操作启用 CSRF：`XSRF-TOKEN` Cookie + `X-XSRF-TOKEN` 请求头，登录前通过
     `GET /api/console/auth/csrf` 获取；
   - 平台管理员由环境变量 `YICHEN_ADMIN_USERNAME` / `YICHEN_ADMIN_PASSWORD` 在启动时幂等初始化，
     不把任何口令写入迁移脚本。

3. **角色与数据边界**
   - `PLATFORM_ADMIN`：无 `merchant_id`，可查看全部商户数据，并可访问商户列表；
   - `MERCHANT_USER`：必须归属一个商户，只读取本商户数据；
   - 商户用户访问他人支付单返回 404 而非 403，避免通过状态码探测资源是否存在。

4. **接口分层**
   - 新增 `/api/console/**` 作为控制台接口，使用会话认证；
   - `/api/payments`、`/api/reconciliation`、`/api/dev` 继续由 API Key 保护，
     `/api/notifications/**` 与 `/actuator/health` 保持公开；
   - Spring Security 对非控制台路径放行并跳过 CSRF，避免影响服务端到服务端调用；
   - 控制台读写采用独立的只读查询仓储，显式拼接 `merchant_id` 条件，不复用写侧聚合仓储。

## 取舍

- **JWT 无状态令牌 vs 会话 Cookie**：控制台是同源 Web 应用，会话 Cookie 更简单，且能直接复用
  服务端会话失效；代价是多实例部署需要会话粘滞或共享会话存储，后续可迁移到 Spring Session。
- **复用开放 API vs 独立控制台命名空间**：多租户读模型与 API Key 调用语义不同，混用会让鉴权与
  审计边界模糊，因此独立 `/api/console`。
- **默认商户归属 vs 按商户签发 API Key**：当前开放 API 只有单一共享密钥，无法识别调用方商户。
  因此新建支付单统一归属 `MRC-DEFAULT`，控制台已具备按商户隔离的读能力；按商户签发密钥、
  真正的多租户写入留待后续里程碑。
- **控制台查询走独立只读仓储 vs 扩展领域聚合**：避免为展示需求把 `merchantId` 塞进支付聚合，
  保持核心模型稳定。

## 后果

- 控制台可登录并按商户查看支付单，平台管理员可跨商户查看；
- 现有开放 API 行为不变，M6 的 API Key 测试与契约保持一致；
- 已知限制一：开放 API 创建的支付单都归默认商户，尚无按商户写入；
- 已知限制二：`channel_statement` 没有商户维度，`recon_batch` 归属只能通过匹配本地单反查商户，
  无主流水归平台；因此对账批次当前只对平台管理员开放完整视图；
- 已知限制三：多实例部署需补齐共享会话或粘滞，生产必须启用 HTTPS。
