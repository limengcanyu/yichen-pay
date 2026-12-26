package io.github.rock.yichen.pay.app.metrics;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcReconciliationRepository;
import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcRefundOrderRepository;
import io.github.rock.yichen.pay.core.payment.RefundStatus;
import io.github.rock.yichen.pay.core.reconciliation.ReconTicketStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 积压类业务指标：退款卡单与对账工单。与 {@link PayMetrics} 分开，避免单一组件依赖过多仓储。
 * Gauge 在每次抓取时查询数据库，查询失败只记 debug 日志并返回 0，不影响主流程。
 */
@Component
public class BacklogMetrics {

    private static final Logger log = LoggerFactory.getLogger(BacklogMetrics.class);
    /** 工单状态与 {@link ReconTicketStatus} 同源：新增状态自动进指标，不再手抄一份（ADR 0170）。 */
    private static final List<String> TICKET_STATUSES =
            Arrays.stream(ReconTicketStatus.values()).map(Enum::name).toList();

    private final JdbcRefundOrderRepository refunds;
    private final JdbcReconciliationRepository reconciliation;
    private final Clock clock;

    public BacklogMetrics(
            MeterRegistry registry,
            JdbcRefundOrderRepository refunds,
            JdbcReconciliationRepository reconciliation,
            Clock clock) {
        this.refunds = refunds;
        this.reconciliation = reconciliation;
        this.clock = clock;

        Gauge.builder("yichen.refund.processing", this, BacklogMetrics::processingRefundCount)
                .description("PROCESSING 状态的退款单数量")
                .register(registry);
        Gauge.builder("yichen.refund.processing.oldest.seconds", this, BacklogMetrics::oldestProcessingSeconds)
                .description("最老 PROCESSING 退款单已等待秒数")
                .register(registry);
        Gauge.builder("yichen.refund.processing.unreviewed", this, BacklogMetrics::processingUnreviewedCount)
                .description("PROCESSING 且没有人工结案标记的退款单数量")
                .register(registry);
        Gauge.builder(
                        "yichen.refund.processing.unreviewed.oldest.seconds",
                        this,
                        BacklogMetrics::oldestProcessingUnreviewedSeconds)
                .description("最老未结案 PROCESSING 退款单已等待秒数")
                .register(registry);
        for (String status : TICKET_STATUSES) {
            Gauge.builder("yichen.reconciliation.tickets", this, metrics -> metrics.ticketCount(status))
                    .description("差错工单数量（按状态）")
                    .tags("status", status)
                    .register(registry);
        }
        Gauge.builder(
                        "yichen.reconciliation.tickets.oldest.open.seconds",
                        this,
                        BacklogMetrics::oldestOpenTicketSeconds)
                .description("最老 OPEN 差错工单已存在秒数")
                .register(registry);
    }

    private double processingRefundCount() {
        try {
            return refunds.countByStatus(RefundStatus.PROCESSING);
        } catch (RuntimeException ex) {
            log.debug("查询退款卡单数量失败", ex);
            return 0;
        }
    }

    private double oldestProcessingSeconds() {
        try {
            return ageSeconds(refunds.oldestCreatedAtByStatus(RefundStatus.PROCESSING));
        } catch (RuntimeException ex) {
            log.debug("查询最老 PROCESSING 退款单失败", ex);
            return 0;
        }
    }

    private double processingUnreviewedCount() {
        try {
            return refunds.countUnreviewedByStatus(RefundStatus.PROCESSING);
        } catch (RuntimeException ex) {
            log.debug("查询未结案退款卡单数量失败", ex);
            return 0;
        }
    }

    private double oldestProcessingUnreviewedSeconds() {
        try {
            return ageSeconds(refunds.oldestUnreviewedCreatedAtByStatus(RefundStatus.PROCESSING));
        } catch (RuntimeException ex) {
            log.debug("查询最老未结案 PROCESSING 退款单失败", ex);
            return 0;
        }
    }

    private double ticketCount(String status) {
        try {
            return reconciliation.countTicketsByStatus(status);
        } catch (RuntimeException ex) {
            log.debug("查询对账工单数量失败: status={}", status, ex);
            return 0;
        }
    }

    private double oldestOpenTicketSeconds() {
        try {
            return ageSeconds(reconciliation.oldestTicketCreatedAt(ReconTicketStatus.OPEN.name()));
        } catch (RuntimeException ex) {
            log.debug("查询最老 OPEN 对账工单失败", ex);
            return 0;
        }
    }

    private double ageSeconds(Optional<Instant> createdAt) {
        Instant now = clock.instant();
        return createdAt
                .map(instant -> (double) Math.max(Duration.between(instant, now).getSeconds(), 0))
                .orElse(0.0);
    }
}
