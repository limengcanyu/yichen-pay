package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

@Service
public class SubscriptionApplicationServiceImpl implements SubscriptionApplicationService {

    /** 未指定到期时间时，账单在账期结束后 7 天到期。 */
    private static final Duration DEFAULT_DUE_AFTER_PERIOD = Duration.ofDays(7);

    private static final int DEFAULT_LIST_LIMIT = 50;
    private static final int MAX_LIST_LIMIT = 200;

    private final SubscriptionRepository subscriptions;
    private final InvoiceRepository invoices;
    private final Clock clock;

    public SubscriptionApplicationServiceImpl(
            SubscriptionRepository subscriptions, InvoiceRepository invoices, Clock clock) {
        this.subscriptions = subscriptions;
        this.invoices = invoices;
        this.clock = clock;
    }

    @Override
    public String createSubscription(CreateSubscriptionCommand command) {
        Instant now = clock.instant();
        Money amount = Money.ofMinor(command.amountMinor(), Currency.getInstance(command.currency()));
        Subscription subscription = Subscription.create(
                "SUB-" + UUID.randomUUID(),
                command.customerId(),
                command.planCode(),
                amount,
                command.periodStart(),
                command.periodEnd(),
                command.trialEnd(),
                now);
        subscriptions.insert(subscription);
        return subscription.id();
    }

    @Override
    public SubscriptionDetail querySubscription(String id) {
        return toDetail(requireSubscription(id));
    }

    @Override
    public List<SubscriptionDetail> listSubscriptions(String customerId, int limit) {
        return subscriptions.findByCustomerId(customerId, clamp(limit)).stream()
                .map(SubscriptionApplicationServiceImpl::toDetail)
                .toList();
    }

    @Override
    public void cancelSubscription(String id) {
        Subscription subscription = requireSubscription(id);
        subscription.cancel(clock.instant());
        subscriptions.update(subscription);
    }

    @Override
    public void activateSubscription(String id) {
        Subscription subscription = requireSubscription(id);
        subscription.activate(clock.instant());
        subscriptions.update(subscription);
    }

    @Override
    public String issueInvoice(String subscriptionId, IssueInvoiceCommand command) {
        Subscription subscription = requireSubscription(subscriptionId);
        return invoices.findBySubscriptionIdAndPeriodStart(subscriptionId, subscription.currentPeriodStart())
                .map(Invoice::id)
                .orElseGet(() -> createInvoice(subscription, command));
    }

    private String createInvoice(Subscription subscription, IssueInvoiceCommand command) {
        Instant now = clock.instant();
        Instant dueAt = command.dueAt() == null
                ? subscription.currentPeriodEnd().plus(DEFAULT_DUE_AFTER_PERIOD)
                : command.dueAt();
        Invoice invoice = Invoice.create(
                "INV-" + UUID.randomUUID(),
                subscription.id(),
                subscription.amount(),
                subscription.currentPeriodStart(),
                subscription.currentPeriodEnd(),
                dueAt,
                now);
        invoice.issue(now);
        try {
            invoices.insert(invoice);
            return invoice.id();
        } catch (DuplicateKeyException ex) {
            // 并发出账时唯一索引兜底，返回已经存在的那张
            return invoices.findBySubscriptionIdAndPeriodStart(subscription.id(), subscription.currentPeriodStart())
                    .map(Invoice::id)
                    .orElseThrow(() -> ex);
        }
    }

    @Override
    public InvoiceDetail queryInvoice(String id) {
        return toDetail(requireInvoice(id));
    }

    @Override
    public List<InvoiceDetail> listInvoices(String subscriptionId, int limit) {
        requireSubscription(subscriptionId);
        return invoices.findBySubscriptionId(subscriptionId, clamp(limit)).stream()
                .map(SubscriptionApplicationServiceImpl::toDetail)
                .toList();
    }

    private Subscription requireSubscription(String id) {
        return subscriptions.findById(id).orElseThrow(() -> new NoSuchElementException("订阅不存在: " + id));
    }

    private Invoice requireInvoice(String id) {
        return invoices.findById(id).orElseThrow(() -> new NoSuchElementException("账单不存在: " + id));
    }

    private int clamp(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIST_LIMIT;
        }
        return Math.min(limit, MAX_LIST_LIMIT);
    }

    private static SubscriptionDetail toDetail(Subscription subscription) {
        return new SubscriptionDetail(
                subscription.id(),
                subscription.customerId(),
                subscription.planCode(),
                subscription.amount().minorUnits(),
                subscription.amount().currency().getCurrencyCode(),
                subscription.status().name(),
                subscription.currentPeriodStart(),
                subscription.currentPeriodEnd(),
                subscription.trialEnd(),
                subscription.isCancelAtPeriodEnd(),
                subscription.createdAt(),
                subscription.updatedAt());
    }

    private static InvoiceDetail toDetail(Invoice invoice) {
        return new InvoiceDetail(
                invoice.id(),
                invoice.subscriptionId(),
                invoice.amount().minorUnits(),
                invoice.amount().currency().getCurrencyCode(),
                invoice.status().name(),
                invoice.periodStart(),
                invoice.periodEnd(),
                invoice.dueAt(),
                invoice.issuedAt(),
                invoice.paidAt(),
                invoice.paymentOrderId(),
                invoice.voidReason(),
                invoice.createdAt(),
                invoice.updatedAt());
    }
}
