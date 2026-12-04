package io.github.rock.yichen.pay.core.payment;

import java.util.Map;
import java.util.Set;

/**
 * 退款单状态。迁移关系是白名单，未列出的迁移一律非法。
 */
public enum RefundStatus {

    /** 已创建，尚未提交渠道。 */
    CREATED,
    /** 已提交渠道，等待结果。 */
    PROCESSING,
    /** 退款成功。 */
    SUCCEEDED,
    /** 退款失败。 */
    FAILED;

    private static final Map<RefundStatus, Set<RefundStatus>> ALLOWED = Map.of(
            CREATED, Set.of(PROCESSING, FAILED),
            PROCESSING, Set.of(SUCCEEDED, FAILED),
            SUCCEEDED, Set.of(),
            FAILED, Set.of()
    );

    public boolean canTransitionTo(RefundStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
