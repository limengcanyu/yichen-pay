package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.PaymentMethodRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 试用到期任务：{@code TRIALING} 且试用已结束时，确保当前账期有账单，并按有没有支付方式分流
 * （ADR 0050）。
 * <p>
 * 有支付方式：账单 {@code dueAt} 取当前时刻，交给 {@link SubscriptionChargeJob} 当轮扣款，
 * 订阅保持 {@code TRIALING}，付款成功由 {@code markInvoicePaid} 转 {@code ACTIVE}。
 * <p>
 * 无支付方式：账单等客户手动支付或绑卡后自动扣款；试用结束后的 {@code trial-grace-days}
 * （默认 14 天）内保持 {@code TRIALING}，超期转 {@code PAST_DUE}，交给 {@code PastDueClosureJob}
 * 按既有宽限期收口。任务可重复执行，出账由账期唯一索引兜底。
 */
@Service
public class TrialExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(TrialExpiryJob.class);

    private final SubscriptionRepository subscriptions;
    private final PaymentMethodRepository paymentMethods;
    private final InvoiceWriter invoiceWriter;
    private final Clock clock;
    private final int batchSize;
    private final int maxBatches;
    private final Duration grace;
    private final Counter invoicedCounter;
    private final Counter graceCounter;
    private final Counter pastDueCounter;
    private final Counter skippedCounter;
    private final Counter failureCounter;
    private final AtomicLong dueGauge = new AtomicLong();

    public TrialExpiryJob(
            SubscriptionRepository subscriptions,
            PaymentMethodRepository paymentMethods,
            InvoiceWriter invoiceWriter,
            MeterRegistry registry,
            Clock clock,
            @Value("${yichen.billing.batch-size:100}") int batchSize,
            @Value("${yichen.billing.max-batches:20}") int maxBatches,
            @Value("${yichen.billing.trial-grace-days:14}") int trialGraceDays) {
        this.subscriptions = subscriptions;
        this.paymentMethods = paymentMethods;
        this.invoiceWriter = invoiceWriter;
        this.clock = clock;
        this.batchSize = Math.max(1, batchSize);
        this.maxBatches = Math.max(1, maxBatches);
        // 宽限期 <= 0 时不转逾期，只出账与计数
        this.grace = trialGraceDays > 0 ? Duration.ofDays(trialGraceDays) : null;
        this.invoicedCounter = Counter.builder("yichen.billing.trial.invoiced")
                .description("试用到期出账次数")
                .register(registry);
        this.graceCounter = Counter.builder("yichen.billing.trial.grace")
                .description("试用到期无支付方式、仍在宽限期的订阅数")
                .register(registry);
        this.pastDueCounter = Counter.builder("yichen.billing.trial.past_due")
                .description("试用到期超过宽限期转入 PAST_DUE 的订阅数")
                .register(registry);
        this.skippedCounter = Counter.builder("yichen.billing.trial.skipped")
                .description("试用到期任务并发冲突跳过的订阅数")
                .register(registry);
        this.failureCounter = Counter.builder("yichen.billing.trial.failures")
                .description("试用到期任务处理失败的订阅数")
                .register(registry);
        Gauge.builder("yichen.billing.trial.due", dueGauge::get)
                .description("试用已到期仍处 TRIALING 的订阅数")
                .register(registry);
    }

    /** 以当前时间为基准执行一次试用到期处理。 */
    public TrialRunSummary runOnce() {
        return runAt(clock.instant());
    }

    /**
     * 以指定时刻为基准执行一次试用到期处理，供调度与测试调用。
     *
     * @param asOf 试用结束时间早于等于该时刻即视为到期
     */
    public TrialRunSummary runAt(Instant asOf) {
        int scanned = 0;
        int invoiced = 0;
        int grace = 0;
        int pastDue = 0;
        int skipped = 0;
        int failed = 0;

        for (int batch = 0; batch < maxBatches; batch++) {
            List<Subscription> expired = subscriptions.findTrialExpired(asOf, batchSize);
            if (expired.isEmpty()) {
                break;
            }
            boolean progressed = false;
            for (Subscription subscription : expired) {
                scanned++;
                try {
                    Outcome outcome = handle(subscription, asOf);
                    // 三条主路径都会先确保账单存在，出账计数与分流结果分开统计
                    if (outcome != Outcome.SKIPPED) {
                        invoiced++;
                    }
                    switch (outcome) {
                        case INVOICED -> progressed = true;
                        case GRACE -> grace++;
                        case PAST_DUE -> {
                            pastDue++;
                            progressed = true;
                        }
                        case SKIPPED -> skipped++;
                    }
                } catch (OptimisticLockConflictException ex) {
                    skipped++;
                    skippedCounter.increment();
                } catch (RuntimeException ex) {
                    failed++;
                    failureCounter.increment();
                    log.warn("试用到期处理失败: subscriptionId={}", subscription.id(), ex);
                }
            }
            if (!progressed || expired.size() < batchSize) {
                break;
            }
        }

        dueGauge.set(subscriptions.countTrialExpired(asOf));
        TrialRunSummary summary = new TrialRunSummary(scanned, invoiced, grace, pastDue, skipped, failed);
        log.info("试用到期任务完成: {}", summary);
        return summary;
    }

    private Outcome handle(Subscription subscription, Instant asOf) {
        boolean hasPaymentMethod =
                paymentMethods.findActiveBySubscriptionId(subscription.id()).isPresent();
        invoiceWriter.issueCurrentPeriod(subscription, hasPaymentMethod ? asOf : null, asOf);
        invoicedCounter.increment();

        if (hasPaymentMethod) {
            // 有卡：保持 TRIALING，账单 dueAt＝当前时刻，扣款任务当轮即可命中
            return Outcome.INVOICED;
        }
        if (grace != null && asOf.isAfter(subscription.trialEnd().plus(grace))) {
            Optional<Subscription> latest = subscriptions.findById(subscription.id());
            if (latest.isEmpty() || latest.get().status() != SubscriptionStatus.TRIALING) {
                return Outcome.SKIPPED;
            }
            Subscription current = latest.get();
            current.markPastDue(asOf);
            subscriptions.update(current);
            pastDueCounter.increment();
            log.warn("试用到期超过宽限期，订阅转 PAST_DUE: subscriptionId={}", current.id());
            return Outcome.PAST_DUE;
        }
        graceCounter.increment();
        return Outcome.GRACE;
    }

    private enum Outcome {
        INVOICED,
        GRACE,
        PAST_DUE,
        SKIPPED
    }

    /** 一次试用到期任务的统计结果。 */
    public record TrialRunSummary(int scanned, int invoiced, int grace, int pastDue, int skipped, int failed) {}
}
