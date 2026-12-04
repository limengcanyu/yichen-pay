package io.github.rock.yichen.pay.core.billing;

import java.util.Map;
import java.util.Set;

/**
 * 账单状态。迁移关系是白名单，未列出的迁移一律非法。
 */
public enum InvoiceStatus {

    /** 草稿，尚未出账。 */
    DRAFT,
    /** 已出账，等待支付。 */
    OPEN,
    /** 已支付，终态。 */
    PAID,
    /** 已作废，终态。 */
    VOID;

    private static final Map<InvoiceStatus, Set<InvoiceStatus>> ALLOWED = Map.of(
            DRAFT, Set.of(OPEN, VOID),
            OPEN, Set.of(PAID, VOID),
            PAID, Set.of(),
            VOID, Set.of()
    );

    public boolean canTransitionTo(InvoiceStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
