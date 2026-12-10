package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.util.Objects;

/**
 * 账单聚合根。表示一个订阅在一段账期内的应收金额，支付结果通过支付单回写。
 */
public final class Invoice {

    private final String id;
    private final String subscriptionId;
    private final Money amount;
    private final Instant periodStart;
    private final Instant periodEnd;
    private final Instant dueAt;
    private final Instant createdAt;

    private InvoiceStatus status;
    private Instant issuedAt;
    private Instant paidAt;
    private String paymentOrderId;
    private String voidReason;
    private Instant updatedAt;
    private long version;

    private Invoice(
            String id,
            String subscriptionId,
            Money amount,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant createdAt) {
        this.id = requireText(id, "账单号");
        this.subscriptionId = requireText(subscriptionId, "订阅号");
        this.amount = Objects.requireNonNull(amount, "金额不能为空");
        if (amount.isZero()) {
            throw new IllegalArgumentException("账单金额必须大于 0");
        }
        this.periodStart = Objects.requireNonNull(periodStart, "账期开始时间不能为空");
        this.periodEnd = Objects.requireNonNull(periodEnd, "账期结束时间不能为空");
        if (!periodEnd.isAfter(periodStart)) {
            throw new IllegalArgumentException("账期结束时间必须晚于开始时间");
        }
        this.dueAt = Objects.requireNonNull(dueAt, "到期时间不能为空");
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.status = InvoiceStatus.DRAFT;
        this.updatedAt = createdAt;
    }

    public static Invoice create(
            String id,
            String subscriptionId,
            Money amount,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant now) {
        return new Invoice(id, subscriptionId, amount, periodStart, periodEnd, dueAt, now);
    }

    /** 出账，账单进入待支付。 */
    public void issue(Instant now) {
        transitionTo(InvoiceStatus.OPEN, now);
        this.issuedAt = now;
    }

    /** 关联支付单后标记已支付。 */
    public void markPaid(String paymentOrderId, Instant now) {
        String orderId = requireText(paymentOrderId, "支付单号");
        transitionTo(InvoiceStatus.PAID, now);
        this.paymentOrderId = orderId;
        this.paidAt = now;
    }

    /** 作废账单，记录原因。 */
    public void voidInvoice(String reason, Instant now) {
        String text = requireText(reason, "作废原因");
        transitionTo(InvoiceStatus.VOID, now);
        this.voidReason = text;
    }

    private void transitionTo(InvoiceStatus next, Instant now) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateTransitionException(id, status, next);
        }
        this.status = next;
        this.updatedAt = Objects.requireNonNull(now, "变更时间不能为空");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + "不能为空");
        }
        return value;
    }

    public String id() {
        return id;
    }

    public String subscriptionId() {
        return subscriptionId;
    }

    public Money amount() {
        return amount;
    }

    public Instant periodStart() {
        return periodStart;
    }

    public Instant periodEnd() {
        return periodEnd;
    }

    public Instant dueAt() {
        return dueAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public InvoiceStatus status() {
        return status;
    }

    public Instant issuedAt() {
        return issuedAt;
    }

    public Instant paidAt() {
        return paidAt;
    }

    public String paymentOrderId() {
        return paymentOrderId;
    }

    public String voidReason() {
        return voidReason;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
