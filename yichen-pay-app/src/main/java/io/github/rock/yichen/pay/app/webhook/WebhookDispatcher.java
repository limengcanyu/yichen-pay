package io.github.rock.yichen.pay.app.webhook;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcOutboxRepository;
import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcOutboxRepository.OutboxRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Outbox 投递器。先抢占事件再发送，失败按指数退避重试，超过上限置为 DEAD。
 */
@Component
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);
    private static final int MAX_ERROR_LENGTH = 500;

    private final JdbcOutboxRepository outbox;
    private final MerchantWebhookConfigRepository configRepository;
    private final WebhookProperties properties;
    private final WebhookSigner signer;
    private final Clock clock;
    private final HttpClient http;

    public WebhookDispatcher(JdbcOutboxRepository outbox,
                             MerchantWebhookConfigRepository configRepository,
                             WebhookProperties properties,
                             WebhookSigner signer,
                             Clock clock) {
        this.outbox = outbox;
        this.configRepository = configRepository;
        this.properties = properties;
        this.signer = signer;
        this.clock = clock;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(properties.getTimeoutSeconds(), 1)))
                .build();
    }

    /**
     * 投递一批到期事件，返回成功条数。供调度器与测试直接调用。
     */
    public int dispatchOnce() {
        Instant now = clock.instant();
        int reclaimed = outbox.reclaimStaleSending(
                now.minusSeconds(Math.max(properties.getSendingTimeoutSeconds(), 0)), now);
        if (reclaimed > 0) {
            log.warn("回收 SENDING 超时事件: count={}", reclaimed);
        }

        // 全局端点需同时具备地址与密钥才可作为回退，避免发送未签名事件
        boolean globalAvailable = !isBlank(properties.getEndpoint())
                && !isBlank(properties.getSecret());
        List<OutboxRecord> due = outbox.findDueDeliverable(
                now, Math.max(properties.getBatchSize(), 1), globalAvailable);
        int delivered = 0;
        for (OutboxRecord record : due) {
            WebhookTarget target = resolveTarget(record);
            if (target == null) {
                // 查询已排除不可投递事件，这里只处理配置在查询后被删除的竞态
                outbox.postpone(record.id(), now.plusSeconds(unroutableRetrySeconds()),
                        "未配置商户或全局 Webhook，暂缓投递");
                continue;
            }
            if (!outbox.claim(record.id(), now)) {
                continue;
            }
            try {
                DeliveryResult result = deliver(record, target);
                if (result.success()) {
                    outbox.markSent(record.id(), clock.instant());
                    delivered++;
                } else {
                    recordFailure(record, result.error());
                }
            } catch (RuntimeException ex) {
                // 签名、数据库等非预期异常也要把事件从 SENDING 放回可重试状态
                recordFailure(record, "投递异常: " + ex.getMessage());
            }
        }
        return delivered;
    }

    /**
     * 优先使用事件归属商户的配置；商户未配置、停用或字段不完整时回退全局配置。
     */
    private WebhookTarget resolveTarget(OutboxRecord record) {
        if (!isBlank(record.merchantId())) {
            MerchantWebhookConfigRepository.WebhookConfig config =
                    configRepository.find(record.merchantId()).orElse(null);
            if (config != null && config.enabled()
                    && !isBlank(config.endpoint()) && !isBlank(config.secret())) {
                return new WebhookTarget(config.endpoint(), config.secret());
            }
        }
        if (!isBlank(properties.getEndpoint()) && !isBlank(properties.getSecret())) {
            return new WebhookTarget(properties.getEndpoint(), properties.getSecret());
        }
        log.debug("Webhook 未配置可用端点: eventId={}, merchantId={}",
                record.id(), record.merchantId());
        return null;
    }

    private long unroutableRetrySeconds() {
        // 未配置端点的事件至少间隔 60 秒再检查，避免每轮轮询重复扫描
        return Math.max(properties.getBaseBackoffSeconds(), 60);
    }

    private DeliveryResult deliver(OutboxRecord record, WebhookTarget target) {
        Instant now = clock.instant();
        String timestamp = String.valueOf(now.getEpochSecond());
        try {
            String signature = signer.sign(target.secret(), timestamp, record.payloadJson());
            HttpRequest request = HttpRequest.newBuilder(URI.create(target.endpoint()))
                    .timeout(Duration.ofSeconds(Math.max(properties.getTimeoutSeconds(), 1)))
                    .header("Content-Type", "application/json")
                    .header("X-Yichen-Event-Id", record.id())
                    .header("X-Yichen-Event-Type", record.eventType())
                    .header("X-Yichen-Timestamp", timestamp)
                    .header("X-Yichen-Signature", "v1=" + signature)
                    .header("X-Yichen-Delivery-Attempt", String.valueOf(record.attempts() + 1))
                    .POST(HttpRequest.BodyPublishers.ofString(record.payloadJson(), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return new DeliveryResult(true, null);
            }
            return new DeliveryResult(false, "HTTP " + response.statusCode());
        } catch (IOException ex) {
            return new DeliveryResult(false, "网络异常: " + ex.getMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new DeliveryResult(false, "投递被中断");
        } catch (IllegalArgumentException ex) {
            return new DeliveryResult(false, "非法 endpoint: " + ex.getMessage());
        }
    }

    private void recordFailure(OutboxRecord record, String error) {
        int attempts = record.attempts() + 1;
        String message = truncate(error);
        if (attempts >= Math.max(properties.getMaxAttempts(), 1)) {
            outbox.markDead(record.id(), message);
            log.warn("Webhook 超过最大投递次数，标记 DEAD: eventId={}, attempts={}, error={}",
                    record.id(), attempts, message);
            return;
        }
        long backoff = backoffSeconds(attempts);
        outbox.markRetry(record.id(), clock.instant().plusSeconds(backoff), message);
        log.info("Webhook 投递失败，{} 秒后重试: eventId={}, attempts={}, error={}",
                backoff, record.id(), attempts, message);
    }

    private long backoffSeconds(int attempts) {
        long base = Math.max(properties.getBaseBackoffSeconds(), 0);
        long max = Math.max(properties.getMaxBackoffSeconds(), 0);
        if (base == 0 || max == 0) {
            return 0;
        }
        // 指数退避：base、2×base、4×base…，封顶 max
        long delay = base;
        for (int i = 1; i < attempts && delay < max; i++) {
            delay = Math.min(delay * 2, max);
        }
        return Math.min(delay, max);
    }

    private String truncate(String error) {
        if (error == null) {
            return "未知错误";
        }
        return error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record DeliveryResult(boolean success, String error) {
    }

    private record WebhookTarget(String endpoint, String secret) {
    }
}
