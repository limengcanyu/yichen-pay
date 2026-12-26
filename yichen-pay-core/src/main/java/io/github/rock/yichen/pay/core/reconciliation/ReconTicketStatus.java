package io.github.rock.yichen.pay.core.reconciliation;

import java.util.Map;
import java.util.Set;

/**
 * 差异工单状态。迁移关系是白名单，未列出的迁移一律非法（ADR 0170）。
 *
 * <p>工单是对账出问题后唯一的人工出口：{@code OPEN} 表示还没人处理，{@code RESOLVED} 表示已核销。
 * {@code RESOLVED} 是终态，要重开只能新建工单。</p>
 */
public enum ReconTicketStatus {

    /** 待处理：差异已生成工单，等运营核销。 */
    OPEN,
    /** 已核销：运营已处理并留下处理说明。 */
    RESOLVED;

    private static final Map<ReconTicketStatus, Set<ReconTicketStatus>> ALLOWED =
            Map.of(OPEN, Set.of(RESOLVED), RESOLVED, Set.of());

    public boolean canTransitionTo(ReconTicketStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
