package io.github.rock.yichen.pay.core.settlement;

import java.util.Map;
import java.util.Set;

/**
 * 结算批次状态。迁移关系是白名单，未列出的迁移一律非法（ADR 0092）。
 * <p>
 * {@code CONFIRMED} 是「运营认了这批数」，{@code SETTLED} 是「钱已经划出去并记了账」。
 * 两者分开：确认不动钱，出账动钱，出问题时要能一眼看出卡在哪一步。
 * <p>
 * {@code SETTLED} 是终态：钱已经出账，改数必须走冲红而不是把单据作废。
 */
public enum SettlementStatus {

    /** 已生成，未确认。运营可以核对明细后再决定。 */
    DRAFT,
    /** 运营已确认这批数，此后不接受改动；只有它才允许进入出账。 */
    CONFIRMED,
    /** 已出账：钱已划给商户并写入结算凭证（ADR 0093）。终态。 */
    SETTLED,
    /** 已作废：区间选错或重复生成时使用。作废是状态，不删明细。 */
    VOID;

    private static final Map<SettlementStatus, Set<SettlementStatus>> ALLOWED = Map.of(
            DRAFT, Set.of(CONFIRMED, VOID),
            CONFIRMED, Set.of(SETTLED, VOID),
            SETTLED, Set.of(),
            VOID, Set.of());

    public boolean canTransitionTo(SettlementStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
