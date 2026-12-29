package io.github.rock.yichen.pay.app.reconciliation;

import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 日终对账自动调度：按 {@code yichen.reconciliation.cron} 对前一业务日触发对账。
 * <p>
 * 默认关闭（{@code yichen.reconciliation.scheduler-enabled=false}），避免测试与演示环境
 * 在意外时刻生成批次。调度异常只记日志，不影响其它定时任务。
 */
@Component
@ConditionalOnProperty(name = "yichen.reconciliation.scheduler-enabled", havingValue = "true")
public class ReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationScheduler.class);

    private final ReconciliationService service;
    private final Clock clock;
    /** 与手动对账一致的业务日时区。 */
    private final ZoneId zone;

    private final ScheduledJobMetrics jobMetrics;

    public ReconciliationScheduler(
            ReconciliationService service,
            Clock clock,
            @Value("${yichen.reconciliation.zone:Asia/Shanghai}") String zone,
            ScheduledJobMetrics jobMetrics) {
        this.service = service;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
        this.jobMetrics = jobMetrics;
        // 装配开关 yichen.reconciliation.scheduler-enabled 默认 false：bean 在即等于启用（ADR 0210）
        jobMetrics.enabled("reconciliation", true);
    }

    @Scheduled(cron = "${yichen.reconciliation.cron:0 30 1 * * ?}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledRun() {
        try {
            ReconciliationService.BatchSummary batch = runOnce();
            log.info("日终对账自动调度完成: bizDate={}, batch={}, diffCount={}", batch.bizDate(), batch.id(), batch.diffCount());
        } catch (RuntimeException ex) {
            jobMetrics.failed("reconciliation");
            log.warn("日终对账自动调度异常", ex);
        }
    }

    /** 对前一业务日执行对账，返回批次摘要；供调度与测试直接调用。 */
    public ReconciliationService.BatchSummary runOnce() {
        LocalDate bizDate = clock.instant().atZone(zone).toLocalDate().minusDays(1);
        return service.reconcile(bizDate);
    }
}
