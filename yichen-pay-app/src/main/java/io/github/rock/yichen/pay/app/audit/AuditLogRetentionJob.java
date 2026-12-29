package io.github.rock.yichen.pay.app.audit;

import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 审计日志保留策略：按天分批删除超过保留期的记录。
 *
 * <p>默认保留 180 天，每天 03:30 执行；{@code retention-days <= 0} 表示永久保留。
 * 删除按批进行并限制单次运行批次上限，避免一次性大删除拖垮数据库。调度异常只记日志，
 * 不影响其它定时任务。
 */
@Component
@ConditionalOnProperty(prefix = "yichen.audit.retention", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AuditLogRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(AuditLogRetentionJob.class);

    /** 一次清理的结果：删除行数、执行批次数与截止时间（永久保留时为 null）。 */
    public record PurgeResult(int deleted, int batches, Instant cutoff) {}

    private final AuditLogRepository repository;
    private final Counter purged;
    private final ScheduledJobMetrics jobMetrics;
    private final Clock clock;
    private final int retentionDays;
    private final int batchSize;
    private final int maxBatches;

    public AuditLogRetentionJob(
            AuditLogRepository repository,
            MeterRegistry registry,
            ScheduledJobMetrics jobMetrics,
            Clock clock,
            @Value("${yichen.audit.retention.days:180}") int retentionDays,
            @Value("${yichen.audit.retention.batch-size:1000}") int batchSize,
            @Value("${yichen.audit.retention.max-batches:50}") int maxBatches) {
        this.repository = repository;
        this.purged =
                Counter.builder("yichen.audit.purged").description("清理的审计日志行数").register(registry);
        this.jobMetrics = jobMetrics;
        this.clock = clock;
        this.retentionDays = retentionDays;
        this.batchSize = Math.max(1, batchSize);
        this.maxBatches = Math.max(1, maxBatches);
        // 装配开关 yichen.audit.retention.enabled 是 matchIfMissing = true：bean 在即等于启用（ADR 0210）
        jobMetrics.enabled("audit-retention", true);
    }

    @Scheduled(cron = "${yichen.audit.retention.cron:0 30 3 * * ?}", zone = "${yichen.schedule.zone:Asia/Shanghai}")
    public void scheduledPurge() {
        try {
            runOnce();
        } catch (RuntimeException ex) {
            jobMetrics.failed("audit-retention");
            log.warn("审计日志清理异常，本次跳过", ex);
        }
    }

    /** 执行一次清理，返回删除统计；供调度与测试直接调用。 */
    public PurgeResult runOnce() {
        if (retentionDays <= 0) {
            return new PurgeResult(0, 0, null);
        }
        Instant cutoff = clock.instant().minus(retentionDays, ChronoUnit.DAYS);
        int total = 0;
        int batches = 0;
        while (batches < maxBatches) {
            int deleted = repository.deleteOlderThan(cutoff, batchSize);
            if (deleted == 0) {
                break;
            }
            total += deleted;
            batches++;
            if (deleted < batchSize) {
                break;
            }
        }
        if (total > 0) {
            purged.increment(total);
            log.info("审计日志清理: deleted={}, batches={}, cutoff={}", total, batches, cutoff);
        }
        return new PurgeResult(total, batches, cutoff);
    }
}
