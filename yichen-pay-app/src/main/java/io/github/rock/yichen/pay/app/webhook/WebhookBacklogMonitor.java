package io.github.rock.yichen.pay.app.webhook;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcOutboxRepository;
import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Webhook 投递积压告警：定时检查最老 PENDING 等待时间与 DEAD 数量，
 * 达到阈值时写 WARN 日志、置告警指标并累加告警次数，恢复后写 INFO 复位。
 *
 * <p>只在状态切换时记录日志与累加计数，避免持续告警刷屏；阈值 <= 0 表示关闭对应条件。
 * 检查本身不修改事件，也不会自动重试，处置仍由控制台的重试入口完成。
 */
@Component
public class WebhookBacklogMonitor {

    private static final Logger log = LoggerFactory.getLogger(WebhookBacklogMonitor.class);

    /** 一次检查的结果；oldestPendingSeconds 无 PENDING 事件时为 0。 */
    record BacklogStatus(long pending, long dead, long oldestPendingSeconds, boolean alerting) {}

    private final JdbcOutboxRepository outbox;
    private final WebhookProperties properties;
    private final Clock clock;
    /** 进入告警的次数，只在无告警切换到告警时累加。 */
    private final Counter alerts;
    /** 最近一次检查的告警状态，1 为告警、0 为正常。 */
    private final AtomicInteger alertingGauge = new AtomicInteger();
    /** 最近一次检查结果，用于判断状态切换；仅在单实例内存中保留。 */
    private volatile BacklogStatus status = new BacklogStatus(0, 0, 0, false);

    private final ScheduledJobMetrics jobMetrics;

    public WebhookBacklogMonitor(
            JdbcOutboxRepository outbox,
            WebhookProperties properties,
            Clock clock,
            MeterRegistry registry,
            ScheduledJobMetrics jobMetrics) {
        this.outbox = outbox;
        this.properties = properties;
        this.clock = clock;
        this.jobMetrics = jobMetrics;
        // 无开关，每轮都执行（ADR 0210）
        jobMetrics.enabled("webhook-backlog", true);
        this.alerts = Counter.builder("yichen.webhook.backlog.alerts")
                .description("进入 Webhook 投递积压告警的次数")
                .register(registry);
        Gauge.builder("yichen.webhook.backlog.alerting", alertingGauge, AtomicInteger::get)
                .description("当前是否处于 Webhook 投递积压告警（1 是 / 0 否）")
                .register(registry);
    }

    @Scheduled(
            fixedDelayString = "${yichen.webhook.alert-interval-ms:60000}",
            initialDelayString = "${yichen.webhook.alert-initial-delay-ms:30000}")
    public void scheduledCheck() {
        try {
            checkOnce();
        } catch (RuntimeException ex) {
            // 这是「告警的检查器」自己失败：既没有日志长久留存，也不会叫醒任何人（ADR 0208）
            jobMetrics.failed("webhook-backlog");
            log.warn("Webhook 积压告警检查异常", ex);
        }
    }

    /** 执行一次检查并更新告警状态；供调度器与测试直接调用。 */
    BacklogStatus checkOnce() {
        Instant now = clock.instant();
        long pending = outbox.countByStatus("PENDING");
        long dead = outbox.countByStatus("DEAD");
        long oldestSeconds = outbox.oldestPendingCreatedAt()
                .map(createdAt -> Math.max(Duration.between(createdAt, now).getSeconds(), 0))
                .orElse(0L);
        boolean alerting = breaches(oldestSeconds, dead);

        BacklogStatus previous = status;
        if (alerting && !previous.alerting()) {
            alerts.increment();
            log.warn(
                    "Webhook 投递积压告警: pending={}, dead={}, oldestPendingSeconds={}, "
                            + "thresholds(pendingSeconds={}, dead={})",
                    pending,
                    dead,
                    oldestSeconds,
                    properties.getAlertPendingSeconds(),
                    properties.getAlertDeadThreshold());
        } else if (!alerting && previous.alerting()) {
            log.info("Webhook 投递积压已恢复: pending={}, dead={}, oldestPendingSeconds={}", pending, dead, oldestSeconds);
        } else if (alerting) {
            log.debug("Webhook 投递积压持续: pending={}, dead={}, oldestPendingSeconds={}", pending, dead, oldestSeconds);
        }

        BacklogStatus current = new BacklogStatus(pending, dead, oldestSeconds, alerting);
        status = current;
        alertingGauge.set(alerting ? 1 : 0);
        return current;
    }

    private boolean breaches(long oldestPendingSeconds, long dead) {
        boolean pendingBreach =
                properties.getAlertPendingSeconds() > 0 && oldestPendingSeconds >= properties.getAlertPendingSeconds();
        boolean deadBreach = properties.getAlertDeadThreshold() > 0 && dead >= properties.getAlertDeadThreshold();
        return pendingBreach || deadBreach;
    }
}
