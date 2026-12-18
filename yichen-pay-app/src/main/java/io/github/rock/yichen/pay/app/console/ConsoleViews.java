package io.github.rock.yichen.pay.app.console;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 控制台接口的请求与响应模型。 */
public final class ConsoleViews {

    private ConsoleViews() {}

    public record LoginRequest(String username, String password) {}

    public record CsrfResponse(String token) {}

    public record PageResponse<T>(List<T> items, long total, int page, int size) {}

    public record UserView(String id, String username, String role, String merchantId, boolean platformAdmin) {

        public static UserView from(ConsoleUser user) {
            return new UserView(user.id(), user.username(), user.role(), user.merchantId(), user.platformAdmin());
        }
    }

    public record PaymentRow(
            String id,
            String merchantId,
            String merchantOrderNo,
            long amountMinor,
            String currency,
            String status,
            String provider,
            String channelTradeNo,
            long refundedMinor,
            Instant createdAt,
            Instant updatedAt) {}

    /** rateLimitPerMinute 为空表示跟随全局商户配额配置。 */
    public record MerchantRow(String id, String code, String name, String status, Integer rateLimitPerMinute) {}

    /** 配额为空或 0 表示跟随全局配置；负数非法。 */
    public record UpdateMerchantQuotaRequest(Integer rateLimitPerMinute) {}

    public record CreateMerchantRequest(String code, String name) {}

    /** 停用后该商户的 API Key 立即无法调用开放接口；仅支持 ACTIVE 与 SUSPENDED。 */
    public record UpdateMerchantStatusRequest(String status) {}

    /** 账单作废原因，必填，去首尾空白后 1–200 字（ADR 0042）。 */
    public record VoidInvoiceRequest(String reason) {}

    public record ApiKeyRow(
            String id,
            String merchantId,
            String name,
            String keyPrefix,
            String status,
            Instant createdAt,
            Instant expiresAt,
            Instant revokedAt) {}

    /** expiresAt 为空表示长期有效，非空时必须晚于当前时间。 */
    public record CreateApiKeyRequest(String name, Instant expiresAt) {}

    /** 轮换时可选设置新密钥的过期时间；为空表示长期有效。 */
    public record RotateApiKeyRequest(Instant expiresAt) {}

    /** key 为一次性明文，只在创建响应中返回，之后无法再次获取。 */
    public record CreateApiKeyResponse(
            String id,
            String merchantId,
            String name,
            String keyPrefix,
            String status,
            Instant createdAt,
            Instant expiresAt,
            String key) {}

    public record CreateUserRequest(String merchantId, String username, String password) {}

    public record UserRow(String id, String username, String role, String merchantId, boolean enabled) {}

    public record RefundRow(
            String id,
            String paymentOrderId,
            String merchantId,
            String merchantOrderNo,
            long amountMinor,
            String currency,
            String status,
            String channelRefundNo,
            String failureReason,
            Instant createdAt,
            Instant updatedAt) {}

    public record ReconBatchRow(
            String id,
            LocalDate bizDate,
            String provider,
            String status,
            int totalCount,
            int matchedCount,
            int diffCount,
            Instant createdAt,
            Instant completedAt) {}

    /** 渠道流水行；provider 为空表示平台视角不区分渠道。 */
    public record ChannelStatementRow(
            long id,
            String provider,
            String kind,
            String bizNo,
            long amountMinor,
            String currency,
            String status,
            Instant occurredAt,
            Instant createdAt) {}

    /** 审计日志行；merchantId 为空表示平台级操作。 */
    public record AuditLogRow(
            long id,
            String actor,
            String action,
            String targetType,
            String targetId,
            String merchantId,
            String detail,
            Instant createdAt) {}

    /** 差错工单处理请求；remark 为空表示仅标记已处理。 */
    public record ResolveTicketRequest(String remark) {}

    /** Webhook 配置视图；secret 只返回是否已配置，不回显明文。 */
    public record WebhookConfigView(
            String merchantId,
            String endpoint,
            boolean enabled,
            boolean secretConfigured,
            Instant createdAt,
            Instant updatedAt) {}

    /** secret 为空表示沿用已保存的密钥。 */
    public record UpdateWebhookConfigRequest(String endpoint, String secret, Boolean enabled) {}

    public record WebhookDeliveryRow(
            String id,
            String merchantId,
            String aggregateType,
            String aggregateId,
            String eventType,
            String status,
            int attempts,
            String lastError,
            Instant createdAt,
            Instant sentAt) {}

    /** 投递积压概览：各状态计数与最老待投递事件时间，按登录商户切片；alerting 表示是否达到告警阈值。 */
    public record WebhookDeliverySummary(
            long pending, long sending, long sent, long dead, Instant oldestPendingCreatedAt, boolean alerting) {}

    /** 扣款尝试：一条关联账单的支付单，attemptNo 为同一账单内按创建顺序的序号。 */
    public record ChargeAttemptRow(
            String paymentOrderId,
            String invoiceId,
            String subscriptionId,
            String customerId,
            int attemptNo,
            long amountMinor,
            String currency,
            String provider,
            String status,
            String channelTradeNo,
            String failureReason,
            Instant createdAt,
            Instant updatedAt) {}

    /** 套餐行：控制台只读投影，与开放 API 的 PlanDetail 字段一致，便于前端复用类型。 */
    public record PlanRow(
            String id,
            String merchantId,
            String code,
            String name,
            long amountMinor,
            String currency,
            int periodDays,
            int trialDays,
            String status,
            Instant createdAt,
            Instant updatedAt) {}

    /** 控制台创建套餐：merchantId 仅平台管理员可用来指定归属，商户用户忽略。 */
    public record CreatePlanConsoleRequest(
            String code,
            String name,
            long amountMinor,
            String currency,
            int periodDays,
            Integer trialDays,
            String merchantId) {}

    /** 订阅行：只读投影，用于控制台按商户查看订阅状态与账期。 */
    public record SubscriptionRow(
            String id,
            String merchantId,
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            String status,
            Instant currentPeriodStart,
            Instant currentPeriodEnd,
            Instant trialEnd,
            boolean cancelAtPeriodEnd,
            Instant createdAt,
            Instant updatedAt) {}

    /** 账单行：订阅与商户沿订阅继承，paidAt 与 paymentOrderId 为空表示尚未收款。 */
    public record InvoiceRow(
            String id,
            String subscriptionId,
            String customerId,
            String merchantId,
            long amountMinor,
            String currency,
            String status,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant paidAt,
            String paymentOrderId,
            Instant createdAt) {}

    /** 手动重扣结果：新支付单号与实际状态，前端据此提示成功或仍失败。 */
    public record ChargeRetryResponse(String paymentOrderId, String status) {}
}
