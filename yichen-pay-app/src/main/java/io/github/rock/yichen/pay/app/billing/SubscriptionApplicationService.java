package io.github.rock.yichen.pay.app.billing;

import java.time.Instant;
import java.util.List;

/** 订阅与账单用例：落库、生命周期与手动出账。不含自动计费任务与扣款。 */
public interface SubscriptionApplicationService {

    String createSubscription(CreateSubscriptionCommand command);

    SubscriptionDetail querySubscription(String id);

    List<SubscriptionDetail> listSubscriptions(String customerId, int limit);

    /** 取消订阅：ACTIVE 登记到期取消，其余状态立即取消。 */
    void cancelSubscription(String id);

    /** 结束试用，进入正常计费。 */
    void activateSubscription(String id);

    /** 按当前账期出账；同一账期重复调用返回既有账单号。 */
    String issueInvoice(String subscriptionId, IssueInvoiceCommand command);

    InvoiceDetail queryInvoice(String id);

    List<InvoiceDetail> listInvoices(String subscriptionId, int limit);

    /**
     * 创建订阅的命令。
     *
     * @param merchantId 订阅归属商户；为空时由调用方的默认商户兜底（ADR 0037）
     */
    record CreateSubscriptionCommand(
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            Instant periodStart,
            Instant periodEnd,
            Instant trialEnd,
            String merchantId) {

        /** 兼容不带商户的调用方，归属落到默认商户。 */
        public CreateSubscriptionCommand(
                String customerId,
                String planCode,
                long amountMinor,
                String currency,
                Instant periodStart,
                Instant periodEnd,
                Instant trialEnd) {
            this(customerId, planCode, amountMinor, currency, periodStart, periodEnd, trialEnd, null);
        }
    }

    /** {@code dueAt} 为空时默认账期结束 + 7 天。 */
    record IssueInvoiceCommand(Instant dueAt) {}

    record SubscriptionDetail(
            String id,
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            String status,
            Instant periodStart,
            Instant periodEnd,
            Instant trialEnd,
            boolean cancelAtPeriodEnd,
            Instant createdAt,
            Instant updatedAt) {}

    record InvoiceDetail(
            String id,
            String subscriptionId,
            long amountMinor,
            String currency,
            String status,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant issuedAt,
            Instant paidAt,
            String paymentOrderId,
            String voidReason,
            Instant createdAt,
            Instant updatedAt) {}
}
