package io.github.rock.yichen.pay.core.payment;

import java.util.Map;
import java.util.Set;

/**
 * 支付单状态。迁移关系是白名单，未列出的迁移一律非法。
 */
public enum PaymentStatus {

    /** 已创建，尚未发起支付。 */
    CREATED,
    /** 支付中，已提交渠道等待结果。 */
    PAYING,
    /** 支付成功。 */
    SUCCEEDED,
    /** 支付失败。 */
    FAILED,
    /** 已关闭。 */
    CLOSED,
    /** 退款中。 */
    REFUNDING,
    /** 部分退款成功。 */
    PARTIALLY_REFUNDED,
    /** 已全额退款。 */
    REFUNDED;

    private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED = Map.of(
            CREATED, Set.of(PAYING, FAILED, CLOSED),
            PAYING, Set.of(SUCCEEDED, FAILED, CLOSED),
            SUCCEEDED, Set.of(REFUNDING),
            REFUNDING, Set.of(SUCCEEDED, PARTIALLY_REFUNDED, REFUNDED),
            PARTIALLY_REFUNDED, Set.of(REFUNDING),
            FAILED, Set.of(),
            CLOSED, Set.of(),
            REFUNDED, Set.of()
    );

    public boolean canTransitionTo(PaymentStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
