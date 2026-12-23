package io.github.rock.yichen.pay.app.console;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 控制台运营总览（ADR 0077 / 0115）：一个只读端点聚合七个区块，口径全部复用各页面已有的投影。
 *
 * <p>只读，不写审计；商户用户由 {@link ConsoleSupport#tenantScope} 收敛为本商户。
 *
 * <p>三类悬置的截止时间在这里按配置算好再交给仓储（ADR 0115）——SQL 里不出现 {@code now()}，
 * 时钟只有一个来源，测试才能把时间钉死。
 */
@RestController
@RequestMapping("/api/console")
public class ConsoleOverviewController {

    private final ConsoleQueryRepository queryRepository;
    private final Clock clock;
    /** 「今日」与对账业务日共用同一个时区（ADR 0077）。 */
    private final ZoneId reconciliationZone;
    /** 普通支付「安静够久」的阈值，与 {@code PaymentRecoverJob} 读同一个配置（ADR 0112）。 */
    private final long paymentStalledAfterHours;
    /** 普通支付「自动机制已放弃」的窗口，与 {@code PaymentRecoverJob} 同源（ADR 0112）。 */
    private final long paymentWindowDays;
    /** 订阅扣款「重放窗口已过」的界限，与 {@code ChargeUnknownResolveJob} 同源（ADR 0035）。 */
    private final long chargeResolveWindowSeconds;
    /** 退款「等太久」的界限，与退款补偿任务同源（ADR 0003）。 */
    private final long refundProcessingTimeoutSeconds;
    /** 人工介入效果的回看窗口（ADR 0118）：`<= 0` 时三项全返回 0，等于关闭统计但字段仍在。 */
    private final long manualActionWindowHours;

    public ConsoleOverviewController(
            ConsoleQueryRepository queryRepository,
            Clock clock,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String reconciliationZone,
            @Value("${yichen.payment.recover.after-hours:24}") long paymentStalledAfterHours,
            @Value("${yichen.payment.recover.window-days:7}") long paymentWindowDays,
            @Value("${yichen.billing.charge.resolve-window-seconds:86400}") long chargeResolveWindowSeconds,
            @Value("${yichen.refund.processing-timeout-seconds:60}") long refundProcessingTimeoutSeconds,
            @Value("${yichen.console.overview.manual-action-window-hours:24}") long manualActionWindowHours) {
        this.queryRepository = queryRepository;
        this.clock = clock;
        this.reconciliationZone = ZoneId.of(reconciliationZone);
        this.paymentStalledAfterHours = Math.max(0, paymentStalledAfterHours);
        this.paymentWindowDays = Math.max(1, paymentWindowDays);
        this.chargeResolveWindowSeconds = Math.max(0, chargeResolveWindowSeconds);
        this.refundProcessingTimeoutSeconds = Math.max(0, refundProcessingTimeoutSeconds);
        this.manualActionWindowHours = manualActionWindowHours;
    }

    /**
     * 运营总览：今日支付/退款、对账积压、账本巡检、Webhook 积压、扣款停滞、三类悬置、人工介入效果。
     *
     * <p>人工介入的窗口（ADR 0118）在这里算好起点再交给仓储，与悬置阈值同一手法：SQL 里不出现 {@code now()}。
     * 窗口 `<= 0` 时把起点设成 `now`，三条聚合自然全为 0。</p>
     */
    @GetMapping("/overview")
    public ConsoleViews.ConsoleOverviewView overview(@AuthenticationPrincipal ConsoleUser user) {
        Instant now = clock.instant();
        ConsoleQueryRepository.ParkedWindows parked = new ConsoleQueryRepository.ParkedWindows(
                now.minusSeconds(paymentStalledAfterHours * 3600),
                now.minus(Duration.ofDays(paymentWindowDays)),
                now.minusSeconds(chargeResolveWindowSeconds),
                now.minusSeconds(refundProcessingTimeoutSeconds));
        Instant manualSince = manualActionWindowHours <= 0 ? now : now.minusSeconds(manualActionWindowHours * 3600);
        return queryRepository.overview(ConsoleSupport.tenantScope(user), now, reconciliationZone, parked, manualSince);
    }
}
