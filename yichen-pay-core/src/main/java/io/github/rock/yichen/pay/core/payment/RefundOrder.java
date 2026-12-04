package io.github.rock.yichen.pay.core.payment;

import io.github.rock.yichen.pay.core.money.Money;

import java.time.Instant;
import java.util.Objects;

/**
 * 退款单聚合根。一个支付单可以对应多张退款单。
 */
public final class RefundOrder {

    private final String id;
    private final String paymentOrderId;
    private final String idempotencyKey;
    private final Money amount;
    private final Instant createdAt;

    private RefundStatus status;
    private String channelRefundNo;
    private String failureReason;
    private Instant updatedAt;
    private long version;

    private RefundOrder(String id, String paymentOrderId, String idempotencyKey, Money amount, Instant createdAt) {
        this.id = requireText(id, "退款单号");
        this.paymentOrderId = requireText(paymentOrderId, "支付单号");
        this.idempotencyKey = requireText(idempotencyKey, "幂等键");
        this.amount = Objects.requireNonNull(amount, "退款金额不能为空");
        if (amount.isZero()) {
            throw new IllegalArgumentException("退款金额必须大于 0");
        }
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.status = RefundStatus.CREATED;
        this.updatedAt = createdAt;
    }

    public static RefundOrder create(String id, String paymentOrderId, String idempotencyKey,
                                     Money amount, Instant now) {
        return new RefundOrder(id, paymentOrderId, idempotencyKey, amount, now);
    }

    /**
     * 从持久化数据恢复聚合，不做状态迁移校验。仅供仓储层使用。
     */
    public static RefundOrder restore(String id, String paymentOrderId, String idempotencyKey,
                                      Money amount, RefundStatus status, String channelRefundNo,
                                      String failureReason, Instant createdAt, Instant updatedAt,
                                      long version) {
        RefundOrder order = new RefundOrder(id, paymentOrderId, idempotencyKey, amount, createdAt);
        order.status = Objects.requireNonNull(status, "状态不能为空");
        order.channelRefundNo = channelRefundNo;
        order.failureReason = failureReason;
        order.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        order.version = version;
        return order;
    }

    public void markProcessing(Instant now) {
        transitionTo(RefundStatus.PROCESSING, now);
    }

    public void markSucceeded(String channelRefundNo, Instant now) {
        String refundNo = requireText(channelRefundNo, "渠道退款号");
        ensureTransition(RefundStatus.SUCCEEDED);
        this.channelRefundNo = refundNo;
        transitionTo(RefundStatus.SUCCEEDED, now);
    }

    public void markFailed(String reason, Instant now) {
        ensureTransition(RefundStatus.FAILED);
        this.failureReason = reason;
        transitionTo(RefundStatus.FAILED, now);
    }

    private void ensureTransition(RefundStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateTransitionException(id, status, next);
        }
    }

    private void transitionTo(RefundStatus next, Instant now) {
        ensureTransition(next);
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

    public String paymentOrderId() {
        return paymentOrderId;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public Money amount() {
        return amount;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public RefundStatus status() {
        return status;
    }

    public String channelRefundNo() {
        return channelRefundNo;
    }

    public String failureReason() {
        return failureReason;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
