package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.util.Objects;

/**
 * 账单聚合根。表示一个订阅在一段账期内的应收金额，支付结果通过支付单回写。
 */
public final class Invoice {

    /** 账单号，平台内全局唯一。 */
    private final String id;
    /** 所属订阅号，一张订阅可按账期生成多张账单。 */
    private final String subscriptionId;
    /** 账单类型：按期账单或升级补差账单。 */
    private final InvoiceKind kind;
    /** 本账期应收金额。 */
    private final Money amount;
    /** 账期开始时间（含）。 */
    private final Instant periodStart;
    /** 账期结束时间（不含），必须晚于开始时间。 */
    private final Instant periodEnd;
    /** 缴费到期时间，用于逾期判断。 */
    private final Instant dueAt;
    /** 创建时间。 */
    private final Instant createdAt;

    /** 当前状态，只能通过状态机迁移。 */
    private InvoiceStatus status;
    /** 出账时间，草稿阶段为空。 */
    private Instant issuedAt;
    /** 支付完成时间，未支付时为空。 */
    private Instant paidAt;
    /** 回写支付结果的支付单号，未支付时为空。 */
    private String paymentOrderId;
    /** 作废原因，仅作废时写入。 */
    private String voidReason;
    /** 最近一次状态变更时间。 */
    private Instant updatedAt;
    /** 乐观锁版本号，持久化更新成功时递增。 */
    private long version;

    private Invoice(
            String id,
            String subscriptionId,
            InvoiceKind kind,
            Money amount,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant createdAt) {
        this.id = requireText(id, "账单号");
        this.subscriptionId = requireText(subscriptionId, "订阅号");
        this.kind = Objects.requireNonNull(kind, "账单类型不能为空");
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
        return create(id, subscriptionId, InvoiceKind.PERIOD, amount, periodStart, periodEnd, dueAt, now);
    }

    /** 指定账单类型创建；补差账单用 {@link InvoiceKind#PRORATION}（ADR 0052）。 */
    public static Invoice create(
            String id,
            String subscriptionId,
            InvoiceKind kind,
            Money amount,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant now) {
        return new Invoice(id, subscriptionId, kind, amount, periodStart, periodEnd, dueAt, now);
    }

    /** 从持久化状态恢复，不再走构造期校验与初始状态。 */
    public static Invoice restore(
            String id,
            String subscriptionId,
            Money amount,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant createdAt,
            InvoiceStatus status,
            Instant issuedAt,
            Instant paidAt,
            String paymentOrderId,
            String voidReason,
            Instant updatedAt,
            long version) {
        return restore(
                id,
                subscriptionId,
                InvoiceKind.PERIOD,
                amount,
                periodStart,
                periodEnd,
                dueAt,
                createdAt,
                status,
                issuedAt,
                paidAt,
                paymentOrderId,
                voidReason,
                updatedAt,
                version);
    }

    /** 带账单类型恢复；迁移前的数据一律是 {@link InvoiceKind#PERIOD}。 */
    public static Invoice restore(
            String id,
            String subscriptionId,
            InvoiceKind kind,
            Money amount,
            Instant periodStart,
            Instant periodEnd,
            Instant dueAt,
            Instant createdAt,
            InvoiceStatus status,
            Instant issuedAt,
            Instant paidAt,
            String paymentOrderId,
            String voidReason,
            Instant updatedAt,
            long version) {
        Invoice invoice = new Invoice(id, subscriptionId, kind, amount, periodStart, periodEnd, dueAt, createdAt);
        invoice.status = Objects.requireNonNull(status, "账单状态不能为空");
        invoice.issuedAt = issuedAt;
        invoice.paidAt = paidAt;
        invoice.paymentOrderId = paymentOrderId;
        invoice.voidReason = voidReason;
        invoice.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        invoice.version = version;
        return invoice;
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

    public InvoiceKind kind() {
        return kind;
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
