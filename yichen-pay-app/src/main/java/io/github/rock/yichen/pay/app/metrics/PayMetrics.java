package io.github.rock.yichen.pay.app.metrics;

import io.github.rock.yichen.pay.app.infrastructure.persistence.JdbcOutboxRepository;
import io.github.rock.yichen.pay.app.webhook.WebhookProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 业务指标采集。支付/退款结果用计数器累加，Outbox 积压与最老事件延迟用 Gauge 在采集时查询。
 */
@Component
public class PayMetrics {

    private static final Logger log = LoggerFactory.getLogger(PayMetrics.class);
    private static final List<String> OUTBOX_STATUSES = List.of("PENDING", "SENDING", "SENT", "DEAD");

    private final MeterRegistry registry;
    private final JdbcOutboxRepository outbox;
    private final Clock clock;

    /** 支付创建次数。 */
    private final Counter paymentsCreated;
    /** 支付成功次数。 */
    private final Counter paymentsSucceeded;
    /** 支付失败次数。 */
    private final Counter paymentsFailed;
    /** 退款成功次数。 */
    private final Counter refundsSucceeded;
    /** 退款失败次数。 */
    private final Counter refundsFailed;

    /** 支付单关闭次数（ADR 0083）。 */
    private final Counter paymentsClosed;

    /** 关单后仍收到成功通知的次数；非零表示有资金到了已关闭的单，需靠对账处置（ADR 0083）。 */
    private final Counter paymentsLateCallbacks;

    public PayMetrics(MeterRegistry registry, JdbcOutboxRepository outbox, WebhookProperties webhook, Clock clock) {
        this.registry = registry;
        this.outbox = outbox;
        this.clock = clock;

        this.paymentsCreated = counter(registry, "created");
        this.paymentsSucceeded = counter(registry, "succeeded");
        this.paymentsFailed = counter(registry, "failed");
        this.refundsSucceeded = refundCounter(registry, "succeeded");
        this.refundsFailed = refundCounter(registry, "failed");
        this.paymentsClosed = counter(registry, "closed");
        this.paymentsLateCallbacks = Counter.builder("yichen.payments.late_callbacks")
                .description("支付单关闭后仍收到成功通知的次数")
                .register(registry);

        for (String status : OUTBOX_STATUSES) {
            Gauge.builder("yichen.outbox.events", outbox, repo -> countByStatus(repo, status))
                    .description("Outbox 事件数量（按状态）")
                    .tags("status", status)
                    .register(registry);
        }
        Gauge.builder("yichen.outbox.oldest.pending.seconds", outbox, this::oldestPendingSeconds)
                .description("最老 PENDING 事件的等待秒数")
                .register(registry);
        Gauge.builder("yichen.webhook.enabled", webhook, props -> props.isEnabled() ? 1 : 0)
                .description("Webhook 投递是否启用（1 启用）；关闭时 Outbox 积压属预期")
                .register(registry);
    }

    public void paymentCreated() {
        paymentsCreated.increment();
    }

    public void paymentSucceeded() {
        paymentsSucceeded.increment();
    }

    public void paymentFailed() {
        paymentsFailed.increment();
    }

    public void paymentClosed() {
        paymentsClosed.increment();
    }

    public void paymentLateCallback() {
        paymentsLateCallbacks.increment();
    }

    public void refundSucceeded() {
        refundsSucceeded.increment();
    }

    public void refundFailed() {
        refundsFailed.increment();
    }

    /**
     * 控制台手动重放退款单（ADR 0117），按结果分标签。
     * <p>
     * 与 {@code refund.succeeded} / {@code refund.failed} 并存：那两个记「钱的结果」，这个记「人来推了一把」，
     * 运维想知道「手动动作有没有变多」时不用去翻审计表。
     */
    public void refundManualReplay(String outcome) {
        Counter.builder("yichen.refund.manual_replay")
                .description("控制台手动重放退款单次数")
                .tag("outcome", outcome)
                .register(registry)
                .increment();
    }

    /**
     * 本该记账却跳过的次数（ADR 0126），按原因分桶。
     *
     * <p>避让是正确行为，所以不配告警规则；但没有计数就无法把「有意跳过」和「bug 导致没记」分开，
     * 账本少一笔时人要先能看见这条线索。</p>
     */
    public void ledgerPostingSkipped(String reason) {
        Counter.builder("yichen.ledger.posting_skipped")
                .description("自动记账被跳过的次数")
                .tag("reason", reason)
                .register(registry)
                .increment();
    }

    /** 渠道调用异常，按渠道与是否可重试区分。 */
    public void channelError(String provider, boolean retryable) {
        Counter.builder("yichen.channel.errors")
                .description("渠道调用异常次数")
                .tags("provider", provider, "retryable", String.valueOf(retryable))
                .register(registry)
                .increment();
    }

    private Counter counter(MeterRegistry registry, String result) {
        return Counter.builder("yichen.payments")
                .description("支付单状态推进次数")
                .tags("result", result)
                .register(registry);
    }

    private Counter refundCounter(MeterRegistry registry, String result) {
        return Counter.builder("yichen.refunds")
                .description("退款结果次数")
                .tags("result", result)
                .register(registry);
    }

    private long countByStatus(JdbcOutboxRepository repo, String status) {
        try {
            return repo.countByStatus(status);
        } catch (RuntimeException ex) {
            log.debug("查询 Outbox 状态指标失败: status={}", status, ex);
            return 0;
        }
    }

    private double oldestPendingSeconds(JdbcOutboxRepository repo) {
        try {
            Instant now = clock.instant();
            return repo.oldestPendingCreatedAt()
                    .map(createdAt ->
                            (double) Math.max(Duration.between(createdAt, now).getSeconds(), 0))
                    .orElse(0.0);
        } catch (RuntimeException ex) {
            log.debug("查询 Outbox 最老 PENDING 指标失败", ex);
            return 0.0;
        }
    }
}
