package io.github.rock.yichen.pay.core.billing;

import java.util.Map;
import java.util.Set;

/**
 * 套餐状态。迁移关系是白名单，未列出的迁移一律非法。
 * <p>
 * 归档不是删除：已被订阅引用的套餐必须保留，存量订阅继续按原参数计费（ADR 0043）。
 */
public enum PlanStatus {

    /** 可用，允许用于创建新订阅。 */
    ACTIVE,
    /** 已归档，不能再用于创建新订阅。 */
    ARCHIVED;

    private static final Map<PlanStatus, Set<PlanStatus>> ALLOWED =
            Map.of(ACTIVE, Set.of(ARCHIVED), ARCHIVED, Set.of());

    public boolean canTransitionTo(PlanStatus next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }

    public boolean isTerminal() {
        return ALLOWED.getOrDefault(this, Set.of()).isEmpty();
    }
}
