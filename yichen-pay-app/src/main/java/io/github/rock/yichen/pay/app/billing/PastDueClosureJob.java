package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 逾期订阅收口：{@code PAST_DUE} 超过宽限期未付清时取消订阅（ADR 0039）。
 * <p>
 * 扣款重试阶梯耗尽只会把订阅置为 {@code PAST_DUE}，没有别的任务再处理它；本任务负责收尾。
 * 取消订阅<strong>不作废账单</strong>：钱仍可能到账（客户换卡后补付），账单继续可收款。
 * 宽限期配成 0 或负数时只扫描与计数、不执行取消，供先观察再开启的团队使用。
 */
@Service
public class PastDueClosureJob {

    private static final Logger log = LoggerFactory.getLogger(PastDueClosureJob.class);

    private final SubscriptionRepository subscriptions;
    private final Clock clock;
    /** 逾期宽限天数；{@code <= 0} 时只统计不取消。 */
    private final int graceDays;

    private final int batchSize;
    private final int maxBatches;

    private final Counter scannedCounter;
    private final Counter canceledCounter;
    private final Counter skippedCounter;
    private final Counter failureCounter;
    /** 已过宽限期仍逾期的订阅数，每轮处理完重算。 */
    private final AtomicLong dueGauge = new AtomicLong();

    public PastDueClosureJob(
            SubscriptionRepository subscriptions,
            MeterRegistry registry,
            Clock clock,
            @Value("${yichen.billing.past-due.grace-days:7}") int graceDays,
            @Value("${yichen.billing.past-due.batch-size:50}") int batchSize,
            @Value("${yichen.billing.past-due.max-batches:20}") int maxBatches) {
        this.subscriptions = subscriptions;
        this.clock = clock;
        this.graceDays = graceDays;
        this.batchSize = Math.max(1, batchSize);
        this.maxBatches = Math.max(1, maxBatches);
        this.scannedCounter = Counter.builder("yichen.billing.past_due.scanned")
                .description("逾期收口扫描的订阅数")
                .register(registry);
        this.canceledCounter = Counter.builder("yichen.billing.past_due.canceled")
                .description("逾期超过宽限期被取消的订阅数")
                .register(registry);
        this.skippedCounter = Counter.builder("yichen.billing.past_due.skipped")
                .description("逾期收口跳过的订阅数（只统计模式或并发冲突）")
                .register(registry);
        this.failureCounter = Counter.builder("yichen.billing.past_due.failures")
                .description("逾期收口处理失败的订阅数")
                .register(registry);
        Gauge.builder("yichen.billing.past_due.due", dueGauge, AtomicLong::doubleValue)
                .description("已过宽限期仍处于 PAST_DUE 的订阅数")
                .register(registry);
    }

    /** 以当前时间为基准执行一次收口。 */
    public ClosureRunSummary runOnce() {
        return runAt(clock.instant());
    }

    /**
     * 以指定时刻为基准执行一次收口，供调度与测试调用。
     *
     * @param asOf 当前时刻；{@code updated_at <= asOf - grace} 的逾期订阅进入处理范围
     */
    public ClosureRunSummary runAt(Instant asOf) {
        Instant cutoff = graceDays > 0 ? asOf.minus(Duration.ofDays(graceDays)) : asOf;
        boolean cancelEnabled = graceDays > 0;
        int scanned = 0;
        int canceled = 0;
        int skipped = 0;
        int failed = 0;

        for (int batch = 0; batch < maxBatches; batch++) {
            List<Subscription> due = subscriptions.findPastDueBefore(cutoff, batchSize);
            if (due.isEmpty()) {
                break;
            }
            boolean progressed = false;
            for (Subscription subscription : due) {
                scanned++;
                scannedCounter.increment();
                if (!cancelEnabled) {
                    skipped++;
                    skippedCounter.increment();
                    continue;
                }
                try {
                    if (close(subscription, asOf)) {
                        canceled++;
                        canceledCounter.increment();
                        progressed = true;
                    } else {
                        skipped++;
                        skippedCounter.increment();
                    }
                } catch (OptimisticLockConflictException ex) {
                    skipped++;
                    skippedCounter.increment();
                } catch (RuntimeException ex) {
                    failed++;
                    failureCounter.increment();
                    log.warn("逾期订阅收口失败: subscriptionId={}", subscription.id(), ex);
                }
            }
            if (!progressed) {
                // 本批没有任何状态变化（只统计模式或全部并发冲突），继续扫同一批只会重复跳过
                break;
            }
            if (due.size() < batchSize) {
                break;
            }
        }

        dueGauge.set(subscriptions.countPastDueBefore(cutoff));
        ClosureRunSummary summary = new ClosureRunSummary(scanned, canceled, skipped, failed, cancelEnabled);
        log.info("逾期订阅收口任务完成: {}", summary);
        return summary;
    }

    /** 取消订阅；状态在扫描后已变化（被人工激活或已取消）时跳过。 */
    private boolean close(Subscription subscription, Instant asOf) {
        if (subscription.status() != SubscriptionStatus.PAST_DUE) {
            return false;
        }
        subscription.cancel(asOf);
        subscriptions.update(subscription);
        log.warn("逾期超过宽限期，订阅已取消: subscriptionId={}, graceDays={}", subscription.id(), graceDays);
        return true;
    }

    /** 一次收口任务的统计结果；{@code cancelEnabled=false} 表示当前为只统计模式。 */
    public record ClosureRunSummary(int scanned, int canceled, int skipped, int failed, boolean cancelEnabled) {}
}
