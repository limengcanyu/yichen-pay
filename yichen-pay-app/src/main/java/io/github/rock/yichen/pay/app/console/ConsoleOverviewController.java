package io.github.rock.yichen.pay.app.console;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制台运营总览（ADR 0077）：一个只读端点聚合六个区块，口径全部复用各页面已有的投影。
 *
 * <p>只读，不写审计；商户用户由 {@link ConsoleSupport#tenantScope} 收敛为本商户。
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleOverviewController {

    private final ConsoleQueryRepository queryRepository;
    private final Clock clock;
    /** 「今日」与对账业务日共用同一个时区（ADR 0077）。 */
    private final ZoneId reconciliationZone;

    public ConsoleOverviewController(
            ConsoleQueryRepository queryRepository,
            Clock clock,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String reconciliationZone) {
        this.queryRepository = queryRepository;
        this.clock = clock;
        this.reconciliationZone = ZoneId.of(reconciliationZone);
    }

    /** 运营总览：今日支付/退款、对账积压、账本巡检、Webhook 积压、扣款停滞。 */
    @GetMapping("/overview")
    public ConsoleViews.ConsoleOverviewView overview(@AuthenticationPrincipal ConsoleUser user) {
        return queryRepository.overview(ConsoleSupport.tenantScope(user), clock.instant(), reconciliationZone);
    }
}
