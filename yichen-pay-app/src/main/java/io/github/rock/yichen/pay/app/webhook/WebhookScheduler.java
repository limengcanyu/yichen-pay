package io.github.rock.yichen.pay.app.webhook;

import io.github.rock.yichen.pay.app.metrics.ScheduledJobMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 后台轮询 Outbox 并触发投递。关闭时事件仍保留在 Outbox，启用后可继续发送。
 */
@Component
public class WebhookScheduler {

    private static final Logger log = LoggerFactory.getLogger(WebhookScheduler.class);

    private final WebhookDispatcher dispatcher;
    private final WebhookProperties properties;
    private final ScheduledJobMetrics jobMetrics;

    public WebhookScheduler(
            WebhookDispatcher dispatcher, WebhookProperties properties, ScheduledJobMetrics jobMetrics) {
        this.dispatcher = dispatcher;
        this.properties = properties;
        this.jobMetrics = jobMetrics;
        // 默认 yichen.webhook.enabled=false：bean 在、每轮 early return（ADR 0210）
        jobMetrics.enabled("webhook-delivery", properties.isEnabled());
    }

    @Scheduled(
            fixedDelayString = "${yichen.webhook.poll-interval-ms:2000}",
            initialDelayString = "${yichen.webhook.initial-delay-ms:2000}")
    public void poll() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            dispatcher.dispatchOnce();
        } catch (RuntimeException ex) {
            jobMetrics.failed("webhook-delivery");
            log.warn("Webhook 轮询异常", ex);
        }
    }
}
