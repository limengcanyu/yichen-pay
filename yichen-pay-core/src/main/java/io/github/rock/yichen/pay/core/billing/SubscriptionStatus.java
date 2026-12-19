package io.github.rock.yichen.pay.core.billing;

import java.util.Map;
import java.util.Set;

/**
 * 订阅状态。迁移关系是白名单，未列出的迁移一律非法。
 */
public enum SubscriptionStatus {

    /** 试用中。 */
    TRIALING,
    /** 正常计费。 */
    ACTIVE,
    /** 扣款失败，等待重试。 */
    PAST_DUE,
    /** 已取消，终态。 */
    CANCELED;

    private static final Map<SubscriptionStatus, Set<SubscriptionStatus>> ALLOWED = Map.of(
            TRIALING, Set.of(ACTIVE, PAST_DUE, CANCELED),
            ACTIVE, Set.of(PAST_DUE, CANCELED),
            PAST_DUE, Set.of(ACTIVE, CANCELED),
            CANCELED, Set.of());

    public boolean canTransitionTo(SubscriptionStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
