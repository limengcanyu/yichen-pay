package io.github.rock.yichen.pay.core.payment;

import io.github.rock.yichen.pay.core.money.Money;
import java.time.Instant;
import java.util.Objects;

/**
 * 支付单聚合根。所有状态变更必须经过状态机校验。
 */
public final class PaymentOrder {

    /** 支付单号，平台内全局唯一。 */
    private final String id;
    /** 商户侧订单号；与幂等键共同保证同一商户内重复创建返回同一支付单。 */
    private final String merchantOrderNo;
    /** 商户提供的幂等键，按商户维度唯一。 */
    private final String idempotencyKey;
    /** 应付金额，同时作为退款累计上限。 */
    private final Money amount;
    /** 创建时间，回调与对账按此归档。 */
    private final Instant createdAt;

    /** 当前状态，只能通过状态机迁移。 */
    private PaymentStatus status;
    /** 当前承接渠道；创建时绑定，退款与回调按此回到原渠道。 */
    private String provider;
    /** 渠道交易号，渠道受理后写入。 */
    private String channelTradeNo;
    /** 已退款金额，不会超过应付金额。 */
    private Money refundedAmount;
    /** 最近一次失败原因，仅用于排查，不直接返回调用方。 */
    private String failureReason;
    /** 最近一次状态变更时间。 */
    private Instant updatedAt;
    /** 乐观锁版本号，持久化更新成功时递增。 */
    private long version;

    private PaymentOrder(String id, String merchantOrderNo, String idempotencyKey, Money amount, Instant createdAt) {
        this.id = requireText(id, "支付单号");
        this.merchantOrderNo = requireText(merchantOrderNo, "商户订单号");
        this.idempotencyKey = requireText(idempotencyKey, "幂等键");
        this.amount = Objects.requireNonNull(amount, "金额不能为空");
        this.createdAt = Objects.requireNonNull(createdAt, "创建时间不能为空");
        this.status = PaymentStatus.CREATED;
        this.refundedAmount = Money.ofMinor(0, amount.currency());
        this.updatedAt = createdAt;
    }

    public static PaymentOrder create(
            String id, String merchantOrderNo, String idempotencyKey, Money amount, Instant now) {
        return new PaymentOrder(id, merchantOrderNo, idempotencyKey, amount, now);
    }

    /**
     * 从持久化数据恢复聚合，不做状态迁移校验。仅供仓储层使用。
     */
    public static PaymentOrder restore(
            String id,
            String merchantOrderNo,
            String idempotencyKey,
            Money amount,
            PaymentStatus status,
            String provider,
            String channelTradeNo,
            Money refundedAmount,
            String failureReason,
            Instant createdAt,
            Instant updatedAt,
            long version) {
        PaymentOrder order = new PaymentOrder(id, merchantOrderNo, idempotencyKey, amount, createdAt);
        order.status = Objects.requireNonNull(status, "状态不能为空");
        order.provider = provider;
        order.channelTradeNo = channelTradeNo;
        order.refundedAmount = Objects.requireNonNull(refundedAmount, "已退款金额不能为空");
        order.failureReason = failureReason;
        order.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        order.version = version;
        return order;
    }

    public void bindProvider(String provider) {
        this.provider = requireText(provider, "渠道标识");
    }

    public void markPaying(Instant now) {
        transitionTo(PaymentStatus.PAYING, now);
    }

    /** 已提交渠道，记录渠道交易号并进入支付中。 */
    public void markSubmitted(String channelTradeNo, Instant now) {
        String tradeNo = requireText(channelTradeNo, "渠道交易号");
        ensureTransition(PaymentStatus.PAYING);
        this.channelTradeNo = tradeNo;
        transitionTo(PaymentStatus.PAYING, now);
    }

    /** 退款失败，支付单回到支付成功状态。 */
    public void cancelRefund(Instant now) {
        transitionTo(PaymentStatus.SUCCEEDED, now);
    }

    public void markSucceeded(String channelTradeNo, Instant now) {
        String tradeNo = requireText(channelTradeNo, "渠道交易号");
        ensureTransition(PaymentStatus.SUCCEEDED);
        this.channelTradeNo = tradeNo;
        transitionTo(PaymentStatus.SUCCEEDED, now);
    }

    public void markFailed(String reason, Instant now) {
        ensureTransition(PaymentStatus.FAILED);
        this.failureReason = reason;
        transitionTo(PaymentStatus.FAILED, now);
    }

    public void close(Instant now) {
        transitionTo(PaymentStatus.CLOSED, now);
    }

    public void startRefund(Instant now) {
        transitionTo(PaymentStatus.REFUNDING, now);
    }

    /**
     * 记录一次退款成功，按剩余可退金额落到部分退款或全额退款。
     */
    public void applyRefund(Money refundAmount, Instant now) {
        Objects.requireNonNull(refundAmount, "退款金额不能为空");
        if (refundAmount.isZero()) {
            throw new IllegalArgumentException("退款金额必须大于 0");
        }
        Money next = refundedAmount.plus(refundAmount);
        if (amount.isLessThan(next)) {
            throw new IllegalArgumentException("退款总额超过支付金额");
        }
        PaymentStatus target = next.equals(amount) ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED;
        ensureTransition(target);
        this.refundedAmount = next;
        transitionTo(target, now);
    }

    private void ensureTransition(PaymentStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateTransitionException(id, status, next);
        }
    }

    private void transitionTo(PaymentStatus next, Instant now) {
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

    public String merchantOrderNo() {
        return merchantOrderNo;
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

    public PaymentStatus status() {
        return status;
    }

    public String provider() {
        return provider;
    }

    public String channelTradeNo() {
        return channelTradeNo;
    }

    public Money refundedAmount() {
        return refundedAmount;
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
