package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.PaymentMethod;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.payment.OptimisticLockConflictException;
import io.github.rock.yichen.pay.core.payment.PaymentStatus;
import io.github.rock.yichen.pay.core.port.ChannelException;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import io.github.rock.yichen.pay.core.port.PaymentMethodRepository;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import io.github.rock.yichen.pay.core.routing.GatewayRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 订阅自动扣款任务：对即将或已经到期的 {@code OPEN} 账单，用订阅的有效支付方式免密扣款。
 * <p>
 * 扣款失败按 {@code retry-delays-days}（默认 1/3/5/7 天）阶梯重试，阶梯耗尽后把 {@code ACTIVE}
 * 订阅转 {@code PAST_DUE}，账单保持 {@code OPEN} 等人工处理（见 ADR 0033）。
 * 尝试序号不落独立表，用账单下 {@code FAILED} 支付单的数量推导，幂等键为
 * {@code PAY-<账单号>-A<尝试序号>}；任务可重复执行，靠在途单唯一约束与幂等键收敛。
 */
@Service
public class SubscriptionChargeJob {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionChargeJob.class);

    private final InvoiceRepository invoices;
    private final SubscriptionRepository subscriptions;
    private final PaymentMethodRepository paymentMethods;
    private final PaymentOrderRepository paymentOrders;
    private final PaymentApplicationService payments;
    private final GatewayRegistry gateways;
    private final Clock clock;
    /** 到期前提前扣款的提前量，给渠道处理与失败重试留时间。 */
    private final Duration lead;
    /** 单次扫描的账单条数。 */
    private final int batchSize;
    /** 失败后每次重试的间隔天数，第 i 条为重试第 i 次前的等待；长度即最大重试次数。 */
    private final List<Integer> retryDelaysDays;

    private final Counter succeededCounter;
    private final Counter failedCounter;
    private final Counter pendingCounter;
    private final Counter skippedCounter;
    private final Counter exhaustedCounter;
    private final Counter failureCounter;

    public SubscriptionChargeJob(
            InvoiceRepository invoices,
            SubscriptionRepository subscriptions,
            PaymentMethodRepository paymentMethods,
            PaymentOrderRepository paymentOrders,
            PaymentApplicationService payments,
            GatewayRegistry gateways,
            MeterRegistry registry,
            Clock clock,
            @Value("${yichen.billing.charge.lead-seconds:86400}") long leadSeconds,
            @Value("${yichen.billing.charge.batch-size:100}") int batchSize,
            @Value("${yichen.billing.charge.retry-delays-days:1,3,5,7}") String retryDelaysDays) {
        this.invoices = invoices;
        this.subscriptions = subscriptions;
        this.paymentMethods = paymentMethods;
        this.paymentOrders = paymentOrders;
        this.payments = payments;
        this.gateways = gateways;
        this.clock = clock;
        this.lead = Duration.ofSeconds(Math.max(0, leadSeconds));
        this.batchSize = Math.max(1, batchSize);
        this.retryDelaysDays = parseDelays(retryDelaysDays);
        this.succeededCounter = Counter.builder("yichen.billing.charge.succeeded")
                .description("自动扣款成功的账单数")
                .register(registry);
        this.failedCounter = Counter.builder("yichen.billing.charge.failed")
                .description("自动扣款被拒的账单数")
                .register(registry);
        this.pendingCounter = Counter.builder("yichen.billing.charge.pending")
                .description("渠道结果未知、留待对账的扣款数")
                .register(registry);
        this.skippedCounter = Counter.builder("yichen.billing.charge.skipped")
                .description("本轮跳过扣款的账单数")
                .register(registry);
        this.exhaustedCounter = Counter.builder("yichen.billing.charge.exhausted")
                .description("重试阶梯耗尽转 PAST_DUE 的订阅数")
                .register(registry);
        this.failureCounter = Counter.builder("yichen.billing.charge.failures")
                .description("扣款任务处理异常的账单数")
                .register(registry);
    }

    /** 以当前时间为基准执行一次扣款任务。 */
    public ChargeRunSummary runOnce() {
        return runAt(clock.instant());
    }

    /**
     * 以指定时刻为基准执行一次扣款任务，供调度与测试调用。
     *
     * @param asOf 当前时刻；到期时间早于 {@code asOf + lead} 的账单进入扣款范围
     */
    public ChargeRunSummary runAt(Instant asOf) {
        List<Invoice> due = invoices.findOpenDueBefore(asOf.plus(lead), batchSize);
        int scanned = 0;
        int charged = 0;
        int failed = 0;
        int pending = 0;
        int skipped = 0;
        int exhausted = 0;

        // 只扫一批：失败账单仍留在待扣集合里，循环重合扫描只会在同一轮里重复扣款
        for (Invoice invoice : due) {
            scanned++;
            try {
                Outcome outcome = attempt(invoice, asOf);
                switch (outcome) {
                    case CHARGED -> {
                        charged++;
                        succeededCounter.increment();
                    }
                    case FAILED -> {
                        failed++;
                        failedCounter.increment();
                    }
                    case PENDING -> {
                        pending++;
                        pendingCounter.increment();
                    }
                    case SKIPPED -> {
                        skipped++;
                        skippedCounter.increment();
                    }
                    case EXHAUSTED -> {
                        exhausted++;
                        exhaustedCounter.increment();
                    }
                }
            } catch (OptimisticLockConflictException ex) {
                skipped++;
                skippedCounter.increment();
            } catch (RuntimeException ex) {
                failed++;
                failureCounter.increment();
                log.warn("自动扣款处理失败: invoiceId={}", invoice.id(), ex);
            }
        }

        ChargeRunSummary summary = new ChargeRunSummary(scanned, charged, failed, pending, skipped, exhausted);
        log.info("订阅自动扣款任务完成: {}", summary);
        return summary;
    }

    private Outcome attempt(Invoice invoice, Instant asOf) {
        // 暂停冻结扣款（ADR 0058）：必须在阶梯判断之前，否则暂停期扫到的账单会被误判成阶梯耗尽
        Optional<Subscription> current = subscriptions.findById(invoice.subscriptionId());
        if (current.map(subscription -> subscription.status() == SubscriptionStatus.PAUSED)
                .orElse(false)) {
            return Outcome.SKIPPED;
        }

        Optional<PaymentOrderRepository.ChargeFailureStats> stats = paymentOrders.chargeFailureStats(invoice.id());
        int attempts = stats.map(PaymentOrderRepository.ChargeFailureStats::failedAttempts)
                .orElse(0);

        // 首次尝试 + 每次重试一条间隔：阶梯长度即重试次数，最多尝试 size + 1 次
        if (attempts > retryDelaysDays.size()) {
            return markExhausted(invoice, asOf);
        }
        if (attempts > 0) {
            Instant nextAttemptAt = stats.get().lastFailedAt().plus(Duration.ofDays(retryDelaysDays.get(attempts - 1)));
            if (asOf.isBefore(nextAttemptAt)) {
                return Outcome.SKIPPED;
            }
        }

        Optional<Subscription> found = subscriptions.findById(invoice.subscriptionId());
        if (found.isEmpty() || found.get().status() == SubscriptionStatus.CANCELED) {
            return Outcome.SKIPPED;
        }
        Optional<PaymentMethod> method = paymentMethods.findActiveBySubscriptionId(invoice.subscriptionId());
        if (method.isEmpty()) {
            return Outcome.SKIPPED;
        }
        if (paymentOrders.findActiveByInvoiceId(invoice.id()).isPresent()) {
            // 已有在途扣款单（含上一轮结果未知的），不重复扣款
            return Outcome.SKIPPED;
        }
        if (!gateways.require(method.get().provider()).supportsCharge()) {
            log.warn(
                    "支付方式所属渠道不支持免密扣款，跳过: invoiceId={}, provider={}",
                    invoice.id(),
                    method.get().provider());
            return Outcome.SKIPPED;
        }

        String orderNo;
        try {
            orderNo = payments.chargeInvoice(new PaymentApplicationService.ChargeCommand(
                    invoice.id(),
                    invoice.id(),
                    method.get().provider(),
                    method.get().token(),
                    invoice.amount(),
                    "PAY-" + invoice.id() + "-A" + (attempts + 1),
                    method.get().id()));
        } catch (ChannelException ex) {
            // retryable 表示渠道结果未知，支付单留在 PAYING，由 ChargeUnknownResolveJob 重放收口
            return ex.retryable() ? Outcome.PENDING : Outcome.FAILED;
        }

        PaymentStatus status =
                PaymentStatus.valueOf(payments.queryPayment(orderNo).status());
        if (status == PaymentStatus.SUCCEEDED) {
            return Outcome.CHARGED;
        }
        return status == PaymentStatus.FAILED ? Outcome.FAILED : Outcome.PENDING;
    }

    /** 阶梯耗尽：把 {@code ACTIVE} 或试用中的订阅转 {@code PAST_DUE}，账单保持待支付（ADR 0050）。 */
    private Outcome markExhausted(Invoice invoice, Instant asOf) {
        Optional<Subscription> found = subscriptions.findById(invoice.subscriptionId());
        if (found.isEmpty()) {
            return Outcome.SKIPPED;
        }
        SubscriptionStatus status = found.get().status();
        if (status != SubscriptionStatus.ACTIVE && status != SubscriptionStatus.TRIALING) {
            return Outcome.SKIPPED;
        }
        Subscription subscription = found.get();
        subscription.markPastDue(asOf);
        subscriptions.update(subscription);
        log.warn("扣款重试阶梯耗尽，订阅转 PAST_DUE: subscriptionId={}, invoiceId={}", subscription.id(), invoice.id());
        return Outcome.EXHAUSTED;
    }

    private static List<Integer> parseDelays(String raw) {
        List<Integer> parsed = Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .map(Integer::valueOf)
                .filter(days -> days > 0)
                .toList();
        if (parsed.isEmpty()) {
            throw new IllegalArgumentException("扣款重试间隔配置不能为空: " + raw);
        }
        return parsed;
    }

    private enum Outcome {
        CHARGED,
        FAILED,
        PENDING,
        SKIPPED,
        EXHAUSTED
    }

    /** 一次扣款任务的统计结果。 */
    public record ChargeRunSummary(int scanned, int charged, int failed, int pending, int skipped, int exhausted) {}
}
