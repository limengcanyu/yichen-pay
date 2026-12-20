package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.InvoiceKind;
import java.time.Instant;
import java.util.List;

/** 订阅与账单用例：落库、生命周期与手动出账。不含自动计费任务与扣款。 */
public interface SubscriptionApplicationService {

    String createSubscription(CreateSubscriptionCommand command);

    /** 不限商户的查询，供平台内部调用；对外接口应传 {@code scopeMerchantId}（ADR 0038）。 */
    default SubscriptionDetail querySubscription(String id) {
        return querySubscription(id, null);
    }

    /** 查询订阅；{@code scopeMerchantId} 非空时不属于该商户按不存在处理。 */
    SubscriptionDetail querySubscription(String id, String scopeMerchantId);

    default List<SubscriptionDetail> listSubscriptions(String customerId, int limit) {
        return listSubscriptions(customerId, limit, null);
    }

    /** 按客户查询订阅；{@code scopeMerchantId} 非空时只返回该商户的订阅。 */
    List<SubscriptionDetail> listSubscriptions(String customerId, int limit, String scopeMerchantId);

    /** 取消订阅：ACTIVE 登记到期取消，其余状态立即取消。 */
    default void cancelSubscription(String id) {
        cancelSubscription(id, null);
    }

    void cancelSubscription(String id, String scopeMerchantId);

    /** 结束试用，进入正常计费。 */
    default void activateSubscription(String id) {
        activateSubscription(id, null);
    }

    void activateSubscription(String id, String scopeMerchantId);

    /** 暂停订阅：账期冻结、不再出账，只允许 ACTIVE（ADR 0057）。 */
    default void pauseSubscription(String id) {
        pauseSubscription(id, null);
    }

    void pauseSubscription(String id, String scopeMerchantId);

    /** 恢复订阅：按暂停时长顺延账期，只允许 PAUSED（ADR 0057）。 */
    default void resumeSubscription(String id) {
        resumeSubscription(id, null);
    }

    void resumeSubscription(String id, String scopeMerchantId);

    /** 按当前账期出账；同一账期重复调用返回既有账单号。 */
    default String issueInvoice(String subscriptionId, IssueInvoiceCommand command) {
        return issueInvoice(subscriptionId, command, null);
    }

    String issueInvoice(String subscriptionId, IssueInvoiceCommand command, String scopeMerchantId);

    default InvoiceDetail queryInvoice(String id) {
        return queryInvoice(id, null);
    }

    InvoiceDetail queryInvoice(String id, String scopeMerchantId);

    /**
     * 作废账单：记录原因并转 {@code VOID}，只作用于账单，不动订阅与账本。
     *
     * @throws InvoiceVoidRejectedException 账单还有在途支付单
     */
    default void voidInvoice(String invoiceId, VoidInvoiceCommand command) {
        voidInvoice(invoiceId, command, null);
    }

    void voidInvoice(String invoiceId, VoidInvoiceCommand command, String scopeMerchantId);

    /**
     * 换套餐：试用期内立即生效，正常计费中登记为下一账期生效（ADR 0051）。
     *
     * @throws PlanChangeRejectedException 套餐已归档或目标与当前等价
     */
    default SubscriptionDetail changePlan(String subscriptionId, ChangePlanCommand command) {
        return changePlan(subscriptionId, command, null);
    }

    SubscriptionDetail changePlan(String subscriptionId, ChangePlanCommand command, String scopeMerchantId);

    /**
     * 换套餐报价（不落库）：升返回 {@code NOW} 与补差金额，降级与试用期返回 {@code NEXT_PERIOD}（ADR 0052）。
     */
    default PlanChangeQuote quotePlanChange(String subscriptionId, String planId) {
        return quotePlanChange(subscriptionId, planId, null);
    }

    PlanChangeQuote quotePlanChange(String subscriptionId, String planId, String scopeMerchantId);

    /** 撤销尚未生效的换套餐登记；没有登记或状态不允许时 409（ADR 0053）。 */
    default SubscriptionDetail cancelPendingPlanChange(String subscriptionId) {
        return cancelPendingPlanChange(subscriptionId, null);
    }

    SubscriptionDetail cancelPendingPlanChange(String subscriptionId, String scopeMerchantId);

    default List<InvoiceDetail> listInvoices(String subscriptionId, int limit) {
        return listInvoices(subscriptionId, limit, null);
    }

    List<InvoiceDetail> listInvoices(String subscriptionId, int limit, String scopeMerchantId);

    /** 按账单类型查询；{@code kind} 为空表示不过滤（ADR 0055）。 */
    default List<InvoiceDetail> listInvoices(String subscriptionId, InvoiceKind kind, int limit) {
        return listInvoices(subscriptionId, kind, limit, null);
    }

    List<InvoiceDetail> listInvoices(String subscriptionId, InvoiceKind kind, int limit, String scopeMerchantId);

    /**
     * 创建订阅的命令。
     *
     * @param merchantId  订阅归属商户；为空时由调用方的默认商户兜底（ADR 0037）
     * @param planPriceId 金额来源的价目版本；直接建订阅（不经过套餐）时为空（ADR 0046）
     * @param period      账期规则快照；为空时续费沿用当前账期长度等长平移（ADR 0049）
     * @param periodAnchorDay 自然月锚定日；非自然月为空
     */
    record CreateSubscriptionCommand(
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            Instant periodStart,
            Instant periodEnd,
            Instant trialEnd,
            String merchantId,
            String planPriceId,
            io.github.rock.yichen.pay.core.billing.BillingPeriod period,
            Integer periodAnchorDay) {

        /** 兼容不记录锚定日的调用方。 */
        public CreateSubscriptionCommand(
                String customerId,
                String planCode,
                long amountMinor,
                String currency,
                Instant periodStart,
                Instant periodEnd,
                Instant trialEnd,
                String merchantId,
                String planPriceId,
                io.github.rock.yichen.pay.core.billing.BillingPeriod period) {
            this(
                    customerId,
                    planCode,
                    amountMinor,
                    currency,
                    periodStart,
                    periodEnd,
                    trialEnd,
                    merchantId,
                    planPriceId,
                    period,
                    null);
        }

        /** 兼容不记录账期规则的调用方。 */
        public CreateSubscriptionCommand(
                String customerId,
                String planCode,
                long amountMinor,
                String currency,
                Instant periodStart,
                Instant periodEnd,
                Instant trialEnd,
                String merchantId,
                String planPriceId) {
            this(
                    customerId,
                    planCode,
                    amountMinor,
                    currency,
                    periodStart,
                    periodEnd,
                    trialEnd,
                    merchantId,
                    planPriceId,
                    null);
        }

        /** 兼容不记录价目来源的调用方。 */
        public CreateSubscriptionCommand(
                String customerId,
                String planCode,
                long amountMinor,
                String currency,
                Instant periodStart,
                Instant periodEnd,
                Instant trialEnd,
                String merchantId) {
            this(
                    customerId,
                    planCode,
                    amountMinor,
                    currency,
                    periodStart,
                    periodEnd,
                    trialEnd,
                    merchantId,
                    null,
                    null,
                    null);
        }

        /** 兼容不带商户的调用方，归属落到默认商户。 */
        public CreateSubscriptionCommand(
                String customerId,
                String planCode,
                long amountMinor,
                String currency,
                Instant periodStart,
                Instant periodEnd,
                Instant trialEnd) {
            this(customerId, planCode, amountMinor, currency, periodStart, periodEnd, trialEnd, null, null, null, null);
        }
    }

    /** {@code dueAt} 为空时默认账期结束 + 7 天。 */
    record IssueInvoiceCommand(Instant dueAt) {}

    /** 作废原因，去首尾空白后 1–200 字。 */
    record VoidInvoiceCommand(String reason) {}

    /** 换套餐命令：只指定目标套餐，金额与账期由套餐的在售价目推导。 */
    record ChangePlanCommand(String planId) {}

    /**
     * 换套餐报价。
     *
     * @param effective            {@code NOW} 立即生效（升级补差）、{@code NOW_REFUND} 立即生效（降级退款）
     *                             或 {@code NEXT_PERIOD} 下一账期生效
     * @param prorationAmountMinor 需补的差额，分；降级与不补差时为 0
     * @param refundAmountMinor    应退的差额，分；升级与未支付时为 0（ADR 0054）
     * @param effectiveAt          立即生效为当前时刻，期末生效为当前账期结束
     */
    record PlanChangeQuote(
            String effective,
            long currentAmountMinor,
            long newAmountMinor,
            long prorationAmountMinor,
            long refundAmountMinor,
            String currency,
            Instant effectiveAt) {}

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
            /** 账期规则快照，存量为空（ADR 0049）。 */
            String periodUnit,
            Integer periodLength,
            /** 自然月锚定日，非自然月为空。 */
            Integer periodAnchorDay,
            /** 待生效套餐编码；为空表示没有待生效变更（ADR 0051）。 */
            String pendingPlanCode,
            /** 待生效每期金额，分。 */
            Long pendingAmountMinor,
            /** 待生效变更的生效时间，等于当前账期结束。 */
            Instant pendingEffectiveAt,
            boolean cancelAtPeriodEnd,
            Instant createdAt,
            Instant updatedAt) {}

    record InvoiceDetail(
            String id,
            String subscriptionId,
            /** {@code PERIOD} 按期账单，{@code PRORATION} 升级补差账单（ADR 0052）。 */
            String kind,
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
