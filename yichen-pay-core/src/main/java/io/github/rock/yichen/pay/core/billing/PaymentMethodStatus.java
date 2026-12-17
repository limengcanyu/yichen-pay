package io.github.rock.yichen.pay.core.billing;

/**
 * 支付方式状态：绑定后为 {@code ACTIVE}，解绑或被新方法替换后为 {@code REVOKED}。
 * <p>
 * 状态只进不退：已吊销的支付方式不会被重新激活，重新绑定会生成新记录。
 */
public enum PaymentMethodStatus {
    ACTIVE,
    REVOKED;

    /** 白名单迁移：仅允许 ACTIVE 吊销。 */
    public boolean canTransitionTo(PaymentMethodStatus next) {
        return this == ACTIVE && next == REVOKED;
    }
}
