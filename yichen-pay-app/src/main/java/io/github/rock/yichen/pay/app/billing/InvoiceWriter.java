package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import java.time.Duration;
import java.time.Instant;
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
