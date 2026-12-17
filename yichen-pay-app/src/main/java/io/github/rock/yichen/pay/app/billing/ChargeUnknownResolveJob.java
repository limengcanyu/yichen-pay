package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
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
 * 有效期）仍未知的单不再重放，只记悬置数量交人工核对。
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
            @Value("${yichen.billing.charge.resolve-batch-size:20}") int batchSize) {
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

        long parked = paymentOrders.countUnknownChargesBefore(windowFloor);
        parkedCount.set(parked);
        if (parked > 0) {
            log.warn("扣款结果未知且已超过重放窗口，需人工在渠道后台核对: count={}", parked);
        }

        List<PaymentOrder> candidates = paymentOrders.findUnknownCharges(windowFloor, readyBefore, batchSize);
        int settled = 0;
        int failed = 0;
        int stillUnknown = 0;
        int unresolvable = 0;
        int failures = 0;

        for (PaymentOrder order : candidates) {
            try {
                switch (payments.settleUnknownCharge(order.id())) {
                    case SUCCEEDED -> {
                        settled++;
                        succeededCounter.increment();
                    }
                    case FAILED -> {
                        failed++;
                        failedCounter.increment();
                    }
                    case STILL_UNKNOWN -> stillUnknown++;
                    case UNRESOLVABLE -> {
                        unresolvable++;
                        unresolvableCounter.increment();
                    }
                    case SKIPPED -> {
                        // 已被回调或别的实例推进，忽略
                    }
                }
            } catch (OptimisticLockConflictException ex) {
                stillUnknown++;
            } catch (RuntimeException ex) {
                failures++;
                failureCounter.increment();
                log.warn("扣款结果收口失败: orderNo={}", order.id(), ex);
            }
        }

        ResolveRunSummary summary =
                new ResolveRunSummary(candidates.size(), settled, failed, stillUnknown, unresolvable, failures, parked);
        log.info("扣款结果未知收口任务完成: {}", summary);
        return summary;
    }

    /** 一次收口任务的统计结果。 */
    public record ResolveRunSummary(
            int scanned, int settled, int failed, int stillUnknown, int unresolvable, int failures, long parked) {}
}
