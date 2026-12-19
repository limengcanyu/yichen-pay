package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceKind;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * 按订阅当前账期出账，手动出账与自动计费任务共用。
 * <p>
 * 幂等由 {@code (subscription_id, period_start)} 唯一索引兜底：已经存在账单时直接返回既有账单号，
 * 并发插入命中重复键时回查一次，不向调用方抛错。
 */
@Component
public class InvoiceWriter {

    /** 未指定到期时间时，账单在账期结束后 7 天到期。 */
    private static final Duration DEFAULT_DUE_AFTER_PERIOD = Duration.ofDays(7);

    private final InvoiceRepository invoices;

    public InvoiceWriter(InvoiceRepository invoices) {
        this.invoices = invoices;
    }

    /**
     * 为订阅的当前账期出账并直接进入 {@code OPEN}。
     *
     * @param dueAt 到期时间，为空时取账期结束 + 7 天
     * @return 账单号；该账期已有账单时返回既有账单号
     */
    public String issueCurrentPeriod(Subscription subscription, Instant dueAt, Instant now) {
        Instant periodStart = subscription.currentPeriodStart();
        return invoices.findBySubscriptionIdAndPeriodStart(subscription.id(), periodStart)
                .map(Invoice::id)
                .orElseGet(() -> create(subscription, dueAt, now));
    }

    /**
     * 升级换套餐的补差账单：账期 {@code [now, currentPeriodEnd)}、立即到期，直接 {@code OPEN}（ADR 0052）。
     * <p>
     * 金额由调用方用 {@code BillingProration} 算好；为 0 时不落账单（返回空），套餐照常切换。
     * 幂等靠「目标与当前套餐一致」的上游校验：升级成功后同一目标再提交会被 409 拒掉。
     */
    public Optional<String> issueProration(Subscription subscription, Money delta, Instant now) {
        if (delta.isZero()) {
            return Optional.empty();
        }
        Invoice invoice = Invoice.create(
                "INV-" + UUID.randomUUID(),
                subscription.id(),
                InvoiceKind.PRORATION,
                delta,
                now,
                subscription.currentPeriodEnd(),
                now,
                now);
        invoice.issue(now);
        invoices.insert(invoice);
        return Optional.of(invoice.id());
    }

    private String create(Subscription subscription, Instant dueAt, Instant now) {
        Invoice invoice = Invoice.create(
                "INV-" + UUID.randomUUID(),
                subscription.id(),
                subscription.amount(),
                subscription.currentPeriodStart(),
                subscription.currentPeriodEnd(),
                dueAt == null ? subscription.currentPeriodEnd().plus(DEFAULT_DUE_AFTER_PERIOD) : dueAt,
                now);
        invoice.issue(now);
        try {
            invoices.insert(invoice);
            return invoice.id();
        } catch (DuplicateKeyException ex) {
            return invoices.findBySubscriptionIdAndPeriodStart(subscription.id(), subscription.currentPeriodStart())
                    .map(Invoice::id)
                    .orElseThrow(() -> ex);
        }
    }
}
