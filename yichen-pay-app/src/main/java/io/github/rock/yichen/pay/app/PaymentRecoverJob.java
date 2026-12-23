package io.github.rock.yichen.pay.app;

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
 * 普通支付单悬置的渠道回查收口（ADR 0112）。
 *
 * <p>订阅扣款单的结果未知由 {@code ChargeUnknownResolveJob} 负责（ADR 0035 / 0036），扫描条件是
 * {@code invoice_id IS NOT NULL}。普通支付单（开放 API 创建、自带收银台）没有那条路径上的
 * 支付方式与幂等键，<b>不能重放</b>——普通支付的渠道创建没带幂等键，重放等于二次下单。所以这里
 * 只做只读回查：{@code queryCharge(orderNo)}。</p>
 *
 * <p>只回查「安静」够久的单（{@code after-hours}，默认 24 小时），给正常 webhook 留足时间；
 * 超过回查窗口（{@code window-days}，默认 7 天）的单不再自动查，只计入 Gauge 交人工核对——
 * 渠道查询有速率配额，不能把它耗在永远不会有答案的单上。</p>
 */
@Service
public class PaymentRecoverJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentRecoverJob.class);

    private final PaymentOrderRepository paymentOrders;
    private final PaymentApplicationService payments;
    private final Clock clock;
    /** 单至少安静这么久才回查，覆盖正常 webhook 投递与重试。 */
    private final Duration quietPeriod;
    /** 回查窗口上限，超过后只计数不再查询。 */
    private final Duration recoverWindow;
    /** 单轮最多回查的条数。 */
    private final int batchSize;

    private final AtomicLong parkedCount = new AtomicLong();
    private final AtomicLong unreviewedCount = new AtomicLong();
    private final Counter succeededCounter;
    private final Counter failedCounter;
    private final Counter stillUnknownCounter;
    private final Counter failureCounter;

    public PaymentRecoverJob(
            PaymentOrderRepository paymentOrders,
            PaymentApplicationService payments,
            MeterRegistry registry,
            Clock clock,
            @Value("${yichen.payment.recover.after-hours:24}") long afterHours,
            @Value("${yichen.payment.recover.window-days:7}") long windowDays,
            @Value("${yichen.payment.recover.batch-size:20}") int batchSize,
            @Value("${yichen.payment.recover.enabled:false}") boolean enabled) {
        this.paymentOrders = paymentOrders;
        this.payments = payments;
        this.clock = clock;
        this.quietPeriod = Duration.ofHours(Math.max(0, afterHours));
        this.recoverWindow = Duration.ofDays(Math.max(1, windowDays));
        this.batchSize = Math.max(1, batchSize);
        this.succeededCounter = Counter.builder("yichen.payments.recover.succeeded")
                .description("回查渠道确认为成功的普通支付单数")
                .register(registry);
        this.failedCounter = Counter.builder("yichen.payments.recover.failed")
                .description("回查渠道确认为失败的普通支付单数")
                .register(registry);
        this.stillUnknownCounter = Counter.builder("yichen.payments.recover.still_unknown")
                .description("渠道侧仍无定论、保留 PAYING 的普通支付单数")
                .register(registry);
        this.failureCounter = Counter.builder("yichen.payments.recover.failures")
                .description("回查渠道抛异常的普通支付单数")
                .register(registry);
        Gauge.builder("yichen.payments.recover.parked", parkedCount::get)
                .description("超出回查窗口仍停在 PAYING 的普通支付单数")
                .register(registry);
        Gauge.builder("yichen.payments.recover.unreviewed", unreviewedCount::get)
                .description("超出回查窗口仍停在 PAYING、且没有人工结案标记的普通支付单数")
                .register(registry);
        // 关掉开关只停调度，parked 会停在上一轮的值；告警靠这个 Gauge 判断「现在是否还在回查」（ADR 0114）
        Gauge.builder("yichen.payments.recover.enabled", () -> enabled ? 1 : 0)
                .description("普通支付单回查任务是否启用")
                .register(registry);
    }

    /** 以当前时间为基准执行一次回查。 */
    public RecoverRunSummary runOnce() {
        return runAt(clock.instant());
    }

    /**
     * 以指定时刻为基准执行一次回查，供调度与测试调用。
     *
     * @param asOf 当前时刻；更新时间早于 {@code asOf - quietPeriod} 且晚于
     *     {@code asOf - recoverWindow} 的单进入处理范围
     */
    public RecoverRunSummary runAt(Instant asOf) {
        Instant readyBefore = asOf.minus(quietPeriod);
        Instant windowFloor = asOf.minus(recoverWindow);

        List<PaymentOrder> candidates = paymentOrders.findRecoverablePayments(readyBefore, windowFloor, batchSize);

        Tally tally = new Tally();
        for (PaymentOrder order : candidates) {
            attempt(() -> payments.recoverUnknownCharge(order.id()), order, tally);
        }

        long parked = paymentOrders.countRecoverableParked(windowFloor);
        parkedCount.set(parked);
        // 告警看的是「还需要人处理几张」（ADR 0119），客观量 parked 保留给面板与排查
        unreviewedCount.set(paymentOrders.countUnreviewedRecoverableParked(windowFloor));
        if (parked > 0) {
            log.warn("普通支付单超出回查窗口仍停在 PAYING，需人工在渠道后台核对: count={}", parked);
        }

        RecoverRunSummary summary = new RecoverRunSummary(
                candidates.size(), tally.succeeded, tally.failed, tally.stillUnknown, tally.failures, parked);
        log.info("普通支付单悬置回查完成: {}", summary);
        return summary;
    }

    /** 单笔回查的异常边界：一张单失败只计数，不中断整批。 */
    private SettlementOutcome attempt(Supplier<SettlementOutcome> action, PaymentOrder order, Tally tally) {
        try {
            SettlementOutcome outcome = action.get();
            switch (outcome) {
                case SUCCEEDED -> tally.succeededAndCount(succeededCounter);
                case FAILED -> tally.failedAndCount(failedCounter);
                case STILL_UNKNOWN -> tally.stillUnknownAndCount(stillUnknownCounter);
                case UNRESOLVABLE -> tally.stillUnknownAndCount(stillUnknownCounter);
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
            log.warn("普通支付单回查失败: orderNo={}", order.id(), ex);
            return SettlementOutcome.STILL_UNKNOWN;
        }
    }

    /** 一次任务的计数累加器。 */
    private static final class Tally {
        private int succeeded;
        private int failed;
        private int stillUnknown;
        private int failures;

        void succeededAndCount(Counter counter) {
            succeeded++;
            counter.increment();
        }

        void failedAndCount(Counter counter) {
            failed++;
            counter.increment();
        }

        void stillUnknownAndCount(Counter counter) {
            stillUnknown++;
            counter.increment();
        }

        void failuresAndCount(Counter counter) {
            failures++;
            counter.increment();
        }
    }

    /** 一次回查任务的统计结果。 */
    public record RecoverRunSummary(
            int scanned, int succeeded, int failed, int stillUnknown, int failures, long parked) {}
}
