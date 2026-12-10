package io.github.rock.yichen.pay.app.webhook;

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

    public WebhookScheduler(WebhookDispatcher dispatcher, WebhookProperties properties) {
        this.dispatcher = dispatcher;
        this.properties = properties;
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
            log.warn("Webhook 轮询异常", ex);
        }
    }
}
