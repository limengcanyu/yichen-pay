package io.github.rock.yichen.pay.core.billing;

import java.util.Map;
import java.util.Set;

/**
 * 价目版本状态。迁移关系是白名单，未列出的迁移一律非法。
 * <p>
 * 只有「在售 → 退役」一条迁移：改价时把旧版本退役并插入新版本（ADR 0046）。
 */
public enum PlanPriceStatus {

    /** 在售：同一套餐同时只允许一个。 */
    ACTIVE,
    /** 已退役：被更新的价目版本替换，只用于历史追溯。 */
    RETIRED;

    private static final Map<PlanPriceStatus, Set<PlanPriceStatus>> ALLOWED =
            Map.of(ACTIVE, Set.of(RETIRED), RETIRED, Set.of());

    public boolean canTransitionTo(PlanPriceStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }
}
