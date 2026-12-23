package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.PaymentApplicationService.SettlementOutcome;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 扣款结果未知的自动收口任务（ADR 0035）。
 * <p>
 * 扫描停在 {@code PAYING} 的扣款单，用原支付方式与原幂等键重放渠道调用拿到确定结果：
 * 成功回写账单、失败落 {@code FAILED}，都不重复扣款。单至少「安静」{@code resolve-after-seconds}
 * 才处理，避免与渠道回调抢同一张单；超过 {@code resolve-window-seconds}（对应 Stripe 幂等键
 * 有效期）仍未知的单不再重放——此时改走只读回查（ADR 0036），按渠道记录的关联单号确认结果，
 * 既不重复扣款，也能把「缺支付方式」与「超过窗口」两类单自动收敛。
 */
@Service
public class ChargeUnknownResolveJob {

    private static final Logger log = LoggerFactory.getLogger(ChargeUnknownResolveJob.class);

    private final PaymentOrderRepository paymentOrders;
    private final PaymentApplicationService payments;
    private final Clock clock;
    /** 单至少安静这么久才重放，给正常回调留时间。 */
    private final Duration readyDelay;
    /** 重放窗口上限，超过后不再重放，避免幂等键失效导致二次扣款。 */
    private final Duration replayWindow;
    /** 单次扫描的扣款单条数。 */
    private final int batchSize;

    private final AtomicLong parkedCount = new AtomicLong();
    private final AtomicLong unreviewedCount = new AtomicLong();
    private final Counter succeededCounter;
    private final Counter failedCounter;
    private final Counter unresolvableCounter;
    private final Counter failureCounter;

    public ChargeUnknownResolveJob(
            PaymentOrderRepository paymentOrders,
            PaymentApplicationService payments,
            MeterRegistry registry,
            Clock clock,
            @Value("${yichen.billing.charge.resolve-after-seconds:600}") long resolveAfterSeconds,
            @Value("${yichen.billing.charge.resolve-window-seconds:86400}") long resolveWindowSeconds,
            @Value("${yichen.billing.charge.resolve-batch-size:20}") int batchSize,
            @Value("${yichen.billing.scheduler-enabled:false}") boolean enabled) {
        this.paymentOrders = paymentOrders;
        this.payments = payments;
        this.clock = clock;
        this.readyDelay = Duration.ofSeconds(Math.max(0, resolveAfterSeconds));
        this.replayWindow = Duration.ofSeconds(Math.max(this.readyDelay.toSeconds(), resolveWindowSeconds));
        this.batchSize = Math.max(1, batchSize);
        this.succeededCounter = Counter.builder("yichen.billing.charge.unknown.succeeded")
                .description("结果未知扣款重放后确认为成功的单数")
                .register(registry);
        this.failedCounter = Counter.builder("yichen.billing.charge.unknown.failed")
                .description("结果未知扣款重放后确认为失败的单数")
                .register(registry);
        this.unresolvableCounter = Counter.builder("yichen.billing.charge.unknown.unresolvable")
                .description("缺少支付方式等原因无法重放、需人工核对的单数")
                .register(registry);
        this.failureCounter = Counter.builder("yichen.billing.charge.unknown.failures")
                .description("收口任务处理异常的单数")
                .register(registry);
        Gauge.builder("yichen.billing.charge.unknown.parked", parkedCount::get)
                .description("超过重放窗口仍停在 PAYING 的扣款单数")
                .register(registry);
        Gauge.builder("yichen.billing.charge.unknown.unreviewed", unreviewedCount::get)
                .description("超过重放窗口仍停在 PAYING、且没有人工结案标记的扣款单数")
                .register(registry);
        // 任务挂在 SubscriptionBillingScheduler 上，按它真实的开关报；关掉后 parked 会停在旧值（ADR 0114）
        Gauge.builder("yichen.billing.charge.unknown.enabled", () -> enabled ? 1 : 0)
                .description("扣款结果未知收口任务是否启用")
                .register(registry);
    }

    /** 以当前时间为基准执行一次收口任务。 */
    public ResolveRunSummary runOnce() {
        return runAt(clock.instant());
    }

    /**
     * 以指定时刻为基准执行一次收口任务，供调度与测试调用。
     *
     * @param asOf 当前时刻；更新时间早于 {@code asOf - readyDelay} 的单进入处理范围
     */
    public ResolveRunSummary runAt(Instant asOf) {
        Instant readyBefore = asOf.minus(readyDelay);
        Instant windowFloor = asOf.minus(replayWindow);

        // 窗口内：先按原幂等键重放，重放不可行时回退只读回查
        List<PaymentOrder> candidates = paymentOrders.findUnknownCharges(windowFloor, readyBefore, batchSize);
        // 窗口外：幂等键可能已过期，只做只读回查，绝不重放
        List<PaymentOrder> parkedCandidates = paymentOrders.findParkedUnknownCharges(windowFloor, batchSize);

        Tally tally = new Tally();
        for (PaymentOrder order : candidates) {
            attempt(() -> payments.settleUnknownCharge(order.id()), order, tally);
        }
        for (PaymentOrder order : parkedCandidates) {
            attempt(() -> payments.recoverUnknownCharge(order.id()), order, tally);
        }

        long parked = paymentOrders.countUnknownChargesBefore(windowFloor);
        parkedCount.set(parked);
        // 告警看的是「还需要人处理几张」（ADR 0119），客观量 parked 保留给面板与排查
        unreviewedCount.set(paymentOrders.countUnreviewedUnknownChargesBefore(windowFloor));
        if (parked > 0) {
            log.warn("扣款结果未知且已超过重放窗口，需人工在渠道后台核对: count={}", parked);
        }

        ResolveRunSummary summary = new ResolveRunSummary(
                candidates.size() + parkedCandidates.size(),
                tally.settled,
                tally.failed,
                tally.stillUnknown,
                tally.unresolvable,
                tally.failures,
                parked);
        log.info("扣款结果未知收口任务完成: {}", summary);
        return summary;
    }

    /** 单次收口动作的异常边界：单笔失败只计数，不中断整批。 */
    private SettlementOutcome attempt(Supplier<SettlementOutcome> action, PaymentOrder order, Tally tally) {
        try {
            SettlementOutcome outcome = action.get();
            switch (outcome) {
                case SUCCEEDED -> tally.settledAndCount(succeededCounter);
                case FAILED -> tally.failedAndCount(failedCounter);
                case STILL_UNKNOWN -> tally.stillUnknown++;
                case UNRESOLVABLE -> tally.unresolvableAndCount(unresolvableCounter);
                case SKIPPED -> {
                    // 已被回调或别的实例推进，忽略
                }
            }
            return outcome;
        } catch (OptimisticLockConflictException ex) {
            tally.stillUnknown++;
            return SettlementOutcome.STILL_UNKNOWN;
        } catch (RuntimeException ex) {
            tally.failuresAndCount(failureCounter);
            log.warn("扣款结果收口失败: orderNo={}", order.id(), ex);
            return SettlementOutcome.STILL_UNKNOWN;
        }
    }

    /** 一次任务的计数累加器。 */
    private static final class Tally {
        private int settled;
        private int failed;
        private int stillUnknown;
        private int unresolvable;
        private int failures;

        void settledAndCount(Counter counter) {
            settled++;
            counter.increment();
        }

        void failedAndCount(Counter counter) {
            failed++;
            counter.increment();
        }

        void unresolvableAndCount(Counter counter) {
            unresolvable++;
            counter.increment();
        }

        void failuresAndCount(Counter counter) {
            failures++;
            counter.increment();
        }
    }

    /** 一次收口任务的统计结果。 */
    public record ResolveRunSummary(
            int scanned, int settled, int failed, int stillUnknown, int unresolvable, int failures, long parked) {}
}
