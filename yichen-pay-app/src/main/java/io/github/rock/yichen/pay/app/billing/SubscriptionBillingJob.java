package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 订阅计费任务：把到期的 {@code ACTIVE} 订阅推进到下一账期，并按新账期自动出账。
 * <p>
 * 账期按订阅快照的 {@link io.github.rock.yichen.pay.core.billing.BillingPeriod} 推进：{@code DAY} 平移天数，
 * {@code MONTH} 按自然月并在月末钳制（ADR 0049）；没有快照的存量订阅沿用当前账期长度等长平移。
 * 任务可重复执行：推进后账期结束时间落到未来，出账由
 * {@code (subscription_id, period_start)} 唯一索引兜底，不会重复生成账单。
 */
@Service
public class SubscriptionBillingJob {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionBillingJob.class);

    private final SubscriptionRepository subscriptions;
    private final InvoiceWriter invoiceWriter;
    private final Clock clock;
    /** 自然月推进使用的时区。 */
    private final ZoneId zone;
    /** 单批扫描条数。 */
    private final int batchSize;
    /** 单次运行最多扫描批次数，用于限定一次任务的总量。 */
    private final int maxBatches;

    private final Counter advancedCounter;
    private final Counter invoiceCounter;
    private final Counter canceledCounter;
    private final Counter skippedCounter;
    private final Counter failureCounter;

    public SubscriptionBillingJob(
            SubscriptionRepository subscriptions,
            InvoiceWriter invoiceWriter,
            MeterRegistry registry,
            Clock clock,
            @Value("${yichen.billing.batch-size:100}") int batchSize,
            @Value("${yichen.billing.max-batches:20}") int maxBatches,
            @Value("${yichen.billing.zone:Asia/Shanghai}") String zone) {
        this.subscriptions = subscriptions;
        this.invoiceWriter = invoiceWriter;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
        this.batchSize = Math.max(1, batchSize);
        this.maxBatches = Math.max(1, maxBatches);
        this.advancedCounter = Counter.builder("yichen.billing.advanced")
                .description("推进到下一账期的订阅数")
                .register(registry);
        this.invoiceCounter = Counter.builder("yichen.billing.invoices.issued")
                .description("计费任务自动开出的账单数")
                .register(registry);
        this.canceledCounter = Counter.builder("yichen.billing.canceled")
                .description("到期取消生效的订阅数")
                .register(registry);
        this.skippedCounter = Counter.builder("yichen.billing.skipped")
                .description("并发冲突跳过的订阅数")
                .register(registry);
        this.failureCounter = Counter.builder("yichen.billing.failures")
                .description("计费任务处理失败的订阅数")
                .register(registry);
    }

    /** 以当前时间为基准执行一次计费任务。 */
    public BillingRunSummary runOnce() {
        return runAt(clock.instant());
    }

    /**
     * 以指定时刻为基准执行一次计费任务，供调度与测试调用。
     *
     * @param asOf 账期结束时间早于等于该时刻即视为到期
     */
    public BillingRunSummary runAt(Instant asOf) {
        int scanned = 0;
        int advanced = 0;
        int invoicesIssued = 0;
        int canceled = 0;
        int skipped = 0;
        int failed = 0;

        for (int batch = 0; batch < maxBatches; batch++) {
            List<Subscription> due = subscriptions.findDueForBilling(asOf, batchSize);
            if (due.isEmpty()) {
                break;
            }
            boolean progressed = false;
            for (Subscription subscription : due) {
                scanned++;
                try {
                    Outcome outcome = advance(subscription, asOf);
                    if (outcome == Outcome.ADVANCED) {
                        advanced++;
                        invoicesIssued++;
                        progressed = true;
                    } else if (outcome == Outcome.CANCELED) {
                        canceled++;
                        progressed = true;
                    }
                } catch (OptimisticLockConflictException ex) {
                    // 并发实例已处理该订阅，交给下一轮
                    skipped++;
                    skippedCounter.increment();
                } catch (RuntimeException ex) {
                    failed++;
                    failureCounter.increment();
                    log.warn("订阅计费失败: subscriptionId={}", subscription.id(), ex);
                }
            }
            if (!progressed) {
                // 本批全部被并发抢占，继续扫同一批只会重复冲突
                break;
            }
            if (due.size() < batchSize) {
                break;
            }
        }

        BillingRunSummary summary = new BillingRunSummary(scanned, advanced, invoicesIssued, canceled, skipped, failed);
        log.info("订阅计费任务完成: {}", summary);
        return summary;
    }

    private Outcome advance(Subscription subscription, Instant asOf) {
        Instant nextStart = subscription.currentPeriodEnd();
        Instant nextEnd = nextPeriodEnd(subscription, nextStart);

        subscription.advancePeriod(nextStart, nextEnd, asOf);
        subscriptions.update(subscription);

        if (subscription.status() == SubscriptionStatus.CANCELED) {
            canceledCounter.increment();
            return Outcome.CANCELED;
        }
        invoiceWriter.issueCurrentPeriod(subscription, null, asOf);
        advancedCounter.increment();
        invoiceCounter.increment();
        return Outcome.ADVANCED;
    }

    /**
     * 计算下一账期结束时间：有账期快照就按单位推进（自然月做月末钳制），否则沿用当前账期长度平移。
     */
    private Instant nextPeriodEnd(Subscription subscription, Instant nextStart) {
        if (subscription.billingPeriod() != null) {
            return subscription.billingPeriod().nextEnd(nextStart, subscription.periodAnchorDay(), zone);
        }
        Duration periodLength = Duration.between(subscription.currentPeriodStart(), subscription.currentPeriodEnd());
        return nextStart.plus(periodLength);
    }

    private enum Outcome {
        ADVANCED,
        CANCELED
    }

    /** 一次计费任务的统计结果。 */
    public record BillingRunSummary(
            int scanned, int advanced, int invoicesIssued, int canceled, int skipped, int failed) {}
}
