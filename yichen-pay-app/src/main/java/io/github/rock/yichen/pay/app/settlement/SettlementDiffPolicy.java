package io.github.rock.yichen.pay.app.settlement;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 差异闸门的策略（ADR 0097）：硬拦还是只告警。
 *
 * <p>默认硬拦。留 {@code yichen.settlement.require-clean-reconciliation=false} 这个口子是因为
 * 渠道侧长期挂账、历史数据回填这类场景里差异可能永远关不掉，硬编码成「永不放行」会把人逼到直接改库。
 * 策略单独成一个 bean，是为了让出账用例和详情视图读的是同一个开关，不各读一遍配置各写一个默认值。</p>
 */
@Component
public class SettlementDiffPolicy {

    private final boolean requireCleanReconciliation;

    public SettlementDiffPolicy(
            @Value("${yichen.settlement.require-clean-reconciliation:true}") boolean requireCleanReconciliation) {
        this.requireCleanReconciliation = requireCleanReconciliation;
    }

    /** 有未闭合差异时是否拒绝出账。 */
    public boolean enforced() {
        return requireCleanReconciliation;
    }
}
