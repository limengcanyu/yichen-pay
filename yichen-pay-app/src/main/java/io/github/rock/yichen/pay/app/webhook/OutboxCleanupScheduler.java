package io.github.rock.yichen.pay.app.webhook;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcOutboxRepository;
import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Outbox 保留策略：定期清理超过保留天数的事件，避免 Webhook 长期关闭或持续投递时
 * outbox_event 表无限增长。PENDING 也纳入保留期，需通过配置权衡事件可追溯时长。
 */
@Component
public class OutboxCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxCleanupScheduler.class);

    private final JdbcOutboxRepository outbox;
    private final WebhookProperties properties;
    private final Clock clock;
    private final ScheduledJobMetrics jobMetrics;

    public OutboxCleanupScheduler(
            JdbcOutboxRepository outbox, WebhookProperties properties, Clock clock, ScheduledJobMetrics jobMetrics) {
        this.outbox = outbox;
        this.properties = properties;
        this.clock = clock;
        this.jobMetrics = jobMetrics;
        // 无开关，每轮都执行（ADR 0210）
        jobMetrics.enabled("outbox-cleanup", true);
    }

    @Scheduled(
            fixedDelayString = "${yichen.webhook.cleanup-interval-ms:3600000}",
            initialDelayString = "${yichen.webhook.cleanup-initial-delay-ms:600000}")
    public void scheduledCleanup() {
        try {
            cleanupOnce();
        } catch (RuntimeException ex) {
            jobMetrics.failed("outbox-cleanup");
            log.warn("Outbox 保留策略清理异常", ex);
        }
    }

    /** 执行一轮清理，返回删除总条数；供调度器与测试直接调用。 */
    public int cleanupOnce() {
        Instant now = clock.instant();
        int deleted = 0;
        deleted += purge("SENT", properties.getSentRetentionDays(), now);
        deleted += purge("DEAD", properties.getDeadRetentionDays(), now);
        deleted += purge("PENDING", properties.getPendingRetentionDays(), now);
        return deleted;
    }

    private int purge(String status, long retentionDays, Instant now) {
        if (retentionDays <= 0) {
            return 0;
        }
        Instant cutoff = now.minus(retentionDays, ChronoUnit.DAYS);
        int deleted = outbox.deleteOlderThan(status, cutoff);
        if (deleted > 0) {
            log.info("Outbox 保留策略清理: status={}, deleted={}, createdBefore={}", status, deleted, cutoff);
        }
        return deleted;
    }
}
