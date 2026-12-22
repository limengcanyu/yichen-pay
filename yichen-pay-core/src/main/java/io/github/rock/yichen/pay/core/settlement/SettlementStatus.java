package io.github.rock.yichen.pay.core.settlement;

import java.util.Map;
import java.util.Set;

/**
 * 结算批次状态。迁移关系是白名单，未列出的迁移一律非法（ADR 0092）。
 * <p>
 * 刻意只到 {@code CONFIRMED}：本步骤只做单据化，出账与打款在 M62-2 才出现，
 * 届时再追加 {@code PAID} —— 状态机立在这里的价值是「谁批准了这批数」有据可查。
 */
public enum SettlementStatus {

    /** 已生成，未确认。运营可以核对明细后再决定。 */
    DRAFT,
    /** 运营已确认这批数，此后不接受改动，也只有它才允许进入出账（M62-2）。 */
    CONFIRMED,
    /** 已作废：区间选错或重复生成时使用。作废是状态，不删明细。 */
    VOID;

    private static final Map<SettlementStatus, Set<SettlementStatus>> ALLOWED =
            Map.of(DRAFT, Set.of(CONFIRMED, VOID), CONFIRMED, Set.of(VOID), VOID, Set.of());

    public boolean canTransitionTo(SettlementStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
