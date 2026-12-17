package io.github.rock.yichen.pay.core.billing;

import io.github.rock.yichen.pay.core.payment.IllegalStateTransitionException;
import java.time.Instant;
import java.util.Objects;

/**
 * 订阅支付方式聚合。只保存渠道返回的 token 与脱敏展示信息，不保存卡号、CVV、完整 PAN。
 * <p>
 * 一个订阅同一时刻最多一个 {@code ACTIVE} 支付方式，唯一性由数据库部分唯一索引兜底。
 */
public final class PaymentMethod {

    /** 支付方式号，平台内全局唯一。 */
    private final String id;
    /** 所属订阅号。 */
    private final String subscriptionId;
    /** 渠道标识，必须是已注册渠道。 */
    private final String provider;
    /** 渠道返回的支付方式 token，只进不出。 */
    private final String token;
    /** 卡组织或钱包品牌，展示用。 */
    private final String brand;
    /** 卡号后四位，展示用。 */
    private final String last4;
    /** 有效期月份，1-12。 */
    private final Integer expMonth;
    /** 有效期年份。 */
    private final Integer expYear;
    /** 绑定时间。 */
    private final Instant createdAt;

    /** 当前状态，只能 ACTIVE → REVOKED。 */
    private PaymentMethodStatus status;
    /** 最近一次状态变更时间。 */
    private Instant updatedAt;
    /** 乐观锁版本号。 */
    private long version;

    private PaymentMethod(
            String id,
            String subscriptionId,
            String provider,
            String token,
            String brand,
            String last4,
            Integer expMonth,
            Integer expYear,
            Instant createdAt) {
        this.id = requireText(id, "支付方式号");
        this.subscriptionId = requireText(subscriptionId, "订阅号");
        this.provider = requireText(provider, "渠道标识");
        this.token = requireText(token, "支付方式 token");
        this.brand = blankToNull(brand);
        this.last4 = requireLast4(last4);
        this.expMonth = requireExpMonth(expMonth);
        this.expYear = requireExpYear(expYear);
        this.createdAt = Objects.requireNonNull(createdAt, "绑定时间不能为空");
        this.status = PaymentMethodStatus.ACTIVE;
        this.updatedAt = createdAt;
    }

    public static PaymentMethod create(
            String id,
            String subscriptionId,
            String provider,
            String token,
            String brand,
            String last4,
            Integer expMonth,
            Integer expYear,
            Instant now) {
        return new PaymentMethod(id, subscriptionId, provider, token, brand, last4, expMonth, expYear, now);
    }

    /** 从持久化状态恢复。 */
    public static PaymentMethod restore(
            String id,
            String subscriptionId,
            String provider,
            String token,
            String brand,
            String last4,
            Integer expMonth,
            Integer expYear,
            PaymentMethodStatus status,
            Instant createdAt,
            Instant updatedAt,
            long version) {
        PaymentMethod method =
                new PaymentMethod(id, subscriptionId, provider, token, brand, last4, expMonth, expYear, createdAt);
        method.status = Objects.requireNonNull(status, "支付方式状态不能为空");
        method.updatedAt = Objects.requireNonNull(updatedAt, "更新时间不能为空");
        method.version = version;
        return method;
    }

    /** 吊销支付方式：解绑，或被新方法替换。 */
    public void revoke(Instant now) {
        if (!status.canTransitionTo(PaymentMethodStatus.REVOKED)) {
            throw new IllegalStateTransitionException(id, status, PaymentMethodStatus.REVOKED);
        }
        this.status = PaymentMethodStatus.REVOKED;
        this.updatedAt = Objects.requireNonNull(now, "变更时间不能为空");
    }

    public boolean isActive() {
        return status == PaymentMethodStatus.ACTIVE;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + "不能为空");
        }
        return value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String requireLast4(String last4) {
        if (last4 == null || last4.isBlank()) {
            return null;
        }
        if (!last4.matches("\\d{4}")) {
            throw new IllegalArgumentException("卡号后四位必须是 4 位数字");
        }
        return last4;
    }

    private static Integer requireExpMonth(Integer expMonth) {
        if (expMonth == null) {
            return null;
        }
        if (expMonth < 1 || expMonth > 12) {
            throw new IllegalArgumentException("有效期月份必须在 1-12 之间");
        }
        return expMonth;
    }

    private static Integer requireExpYear(Integer expYear) {
        if (expYear == null) {
            return null;
        }
        if (expYear < 2000 || expYear > 2200) {
            throw new IllegalArgumentException("有效期年份不合法");
        }
        return expYear;
    }

    public String id() {
        return id;
    }

    public String subscriptionId() {
        return subscriptionId;
    }

    public String provider() {
        return provider;
    }

    public String token() {
        return token;
    }

    public String brand() {
        return brand;
    }

    public String last4() {
        return last4;
    }

    public Integer expMonth() {
        return expMonth;
    }

    public Integer expYear() {
        return expYear;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public PaymentMethodStatus status() {
        return status;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
