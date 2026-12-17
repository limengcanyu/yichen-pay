package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 账单逾期任务：把已过到期时间仍为 {@code OPEN} 的账单对应的 {@code ACTIVE} 订阅置为
 * {@code PAST_DUE}。
 * <p>
 * 不改账单状态（账单没有逾期状态，仍可收款）；订阅已非 {@code ACTIVE} 时跳过，任务可重复执行。
 */
@Service
public class InvoiceOverdueJob {

    private static final Logger log = LoggerFactory.getLogger(InvoiceOverdueJob.class);

    private final InvoiceRepository invoices;
    private final SubscriptionRepository subscriptions;
    private final Clock clock;
    private final int batchSize;
    private final int maxBatches;
    private final Counter overdueCounter;
    private final Counter failureCounter;

    public InvoiceOverdueJob(
            InvoiceRepository invoices,
            SubscriptionRepository subscriptions,
            MeterRegistry registry,
            Clock clock,
            @Value("${yichen.billing.batch-size:100}") int batchSize,
            @Value("${yichen.billing.max-batches:20}") int maxBatches) {
        this.invoices = invoices;
        this.subscriptions = subscriptions;
        this.clock = clock;
        this.batchSize = Math.max(1, batchSize);
        this.maxBatches = Math.max(1, maxBatches);
        this.overdueCounter = Counter.builder("yichen.billing.overdue")
                .description("因账单逾期转入 PAST_DUE 的订阅数")
                .register(registry);
        this.failureCounter = Counter.builder("yichen.billing.overdue.failures")
                .description("逾期任务处理失败的账单数")
                .register(registry);
    }

    /** 以当前时间为基准执行一次逾期检查。 */
    public OverdueRunSummary runOnce() {
        return runAt(clock.instant());
    }

    /**
     * 以指定时刻为基准执行一次逾期检查，供调度与测试调用。
     *
     * @param asOf 到期时间早于等于该时刻即视为逾期
     */
    public OverdueRunSummary runAt(Instant asOf) {
        int scanned = 0;
        int marked = 0;
        int skipped = 0;
        int failed = 0;

        for (int batch = 0; batch < maxBatches; batch++) {
            List<Invoice> overdue = invoices.findOpenDueBefore(asOf, batchSize);
            if (overdue.isEmpty()) {
                break;
            }
            boolean progressed = false;
            for (Invoice invoice : overdue) {
                scanned++;
                try {
                    if (markPastDue(invoice, asOf)) {
                        marked++;
                        progressed = true;
                    } else {
                        skipped++;
                    }
                } catch (OptimisticLockConflictException ex) {
                    skipped++;
                } catch (RuntimeException ex) {
                    failed++;
                    failureCounter.increment();
                    log.warn("账单逾期处理失败: invoiceId={}", invoice.id(), ex);
                }
            }
            if (!progressed) {
                // 本批没有任何状态变化，继续扫同一批只会重复跳过
                break;
            }
            if (overdue.size() < batchSize) {
                break;
            }
        }

        OverdueRunSummary summary = new OverdueRunSummary(scanned, marked, skipped, failed);
        log.info("账单逾期任务完成: {}", summary);
        return summary;
    }

    private boolean markPastDue(Invoice invoice, Instant asOf) {
        Optional<Subscription> found = subscriptions.findById(invoice.subscriptionId());
        if (found.isEmpty()) {
            return false;
        }
        Subscription subscription = found.get();
        if (subscription.status() != SubscriptionStatus.ACTIVE) {
            return false;
        }
        subscription.markPastDue(asOf);
        subscriptions.update(subscription);
        overdueCounter.increment();
        return true;
    }

    /** 一次逾期检查的统计结果。 */
    public record OverdueRunSummary(int scanned, int marked, int skipped, int failed) {}
}
