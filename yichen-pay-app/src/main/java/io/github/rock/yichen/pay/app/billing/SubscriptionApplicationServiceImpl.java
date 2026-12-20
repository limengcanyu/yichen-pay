package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.core.billing.BillingProration;
import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceStatus;
import io.github.rock.yichen.pay.core.billing.Plan;
import io.github.rock.yichen.pay.core.billing.PlanPrice;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.PlanRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SubscriptionApplicationServiceImpl implements SubscriptionApplicationService {

    private static final int DEFAULT_LIST_LIMIT = 50;
    private static final int MAX_LIST_LIMIT = 200;
    /** 作废原因的业务上限，表列 512 留余量。 */
    private static final int MAX_VOID_REASON_LENGTH = 200;
    /** 报价口径：立即生效 / 下一账期生效。 */
    private static final String EFFECTIVE_NOW = "NOW";

    private static final String EFFECTIVE_NEXT_PERIOD = "NEXT_PERIOD";

    private final SubscriptionRepository subscriptions;
    private final InvoiceRepository invoices;
    private final InvoiceWriter invoiceWriter;
    private final PaymentOrderRepository paymentOrders;
    private final PlanRepository plans;
    private final Clock clock;
    /** 调用方没有携带商户时的兜底归属。 */
    private final String defaultMerchantId;

    public SubscriptionApplicationServiceImpl(
            SubscriptionRepository subscriptions,
            InvoiceRepository invoices,
            InvoiceWriter invoiceWriter,
            PaymentOrderRepository paymentOrders,
            PlanRepository plans,
            Clock clock,
            @Value("${yichen.console.default-merchant-id:MRC-DEFAULT}") String defaultMerchantId) {
        this.subscriptions = subscriptions;
        this.invoices = invoices;
        this.invoiceWriter = invoiceWriter;
        this.paymentOrders = paymentOrders;
        this.plans = plans;
        this.clock = clock;
        this.defaultMerchantId = defaultMerchantId;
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
                now,
                command.period(),
                command.periodAnchorDay());
        subscriptions.insert(subscription, resolveMerchantId(command.merchantId()), command.planPriceId());
        return subscription.id();
    }

    /** 商户归属只认鉴权上下文与默认商户，不接受请求体自报（ADR 0037）。 */
    private String resolveMerchantId(String merchantId) {
        return merchantId == null || merchantId.isBlank() ? defaultMerchantId : merchantId;
    }

    @Override
    public SubscriptionDetail querySubscription(String id, String scopeMerchantId) {
        return toDetail(requireSubscription(id, scopeMerchantId));
    }

    @Override
    public List<SubscriptionDetail> listSubscriptions(String customerId, int limit, String scopeMerchantId) {
        return subscriptions.findByCustomerId(customerId, scopeMerchantId, clamp(limit)).stream()
                .map(SubscriptionApplicationServiceImpl::toDetail)
                .toList();
    }

    @Override
    public void cancelSubscription(String id, String scopeMerchantId) {
        Subscription subscription = requireSubscription(id, scopeMerchantId);
        subscription.cancel(clock.instant());
        subscriptions.update(subscription);
    }

    @Override
    public void activateSubscription(String id, String scopeMerchantId) {
        Subscription subscription = requireSubscription(id, scopeMerchantId);
        subscription.activate(clock.instant());
        subscriptions.update(subscription);
    }

    @Override
    public String issueInvoice(String subscriptionId, IssueInvoiceCommand command, String scopeMerchantId) {
        Subscription subscription = requireSubscription(subscriptionId, scopeMerchantId);
        return invoiceWriter.issueCurrentPeriod(subscription, command.dueAt(), clock.instant());
    }

    @Override
    @Transactional
    public SubscriptionDetail changePlan(String subscriptionId, ChangePlanCommand command, String scopeMerchantId) {
        Subscription subscription = requireSubscription(subscriptionId, scopeMerchantId);
        if (command == null || command.planId() == null || command.planId().isBlank()) {
            throw new IllegalArgumentException("目标套餐不能为空");
        }
        Plan plan = plans.findById(command.planId())
                .orElseThrow(() -> new NoSuchElementException("套餐不存在: " + command.planId()));
        PlanPrice price = requirePlanForChange(subscription, plan, scopeMerchantId);
        Money amount = price.amount();
        Instant now = clock.instant();
        if (subscription.status() == SubscriptionStatus.TRIALING) {
            // 试用期还没收款，直接换，试用到期按新金额出账
            subscription.changePlanNow(plan.code(), amount, price.id(), now);
        } else if (subscription.status() == SubscriptionStatus.ACTIVE && isUpgrade(subscription, amount)) {
            // 升级：立即生效 + 按剩余时间补差（ADR 0052）
            Money delta = BillingProration.upgradeDelta(
                    subscription.amount(),
                    amount,
                    subscription.currentPeriodStart(),
                    subscription.currentPeriodEnd(),
                    now);
            if (!now.isBefore(subscription.currentPeriodEnd())) {
                throw new PlanChangeRejectedException("当前账期已结束，请等计费任务推进后再升级");
            }
            subscription.upgradePlanNow(plan.code(), amount, price.id(), now);
            invoiceWriter.issueProration(subscription, delta, now);
        } else if (subscription.status() == SubscriptionStatus.ACTIVE) {
            // 降级或等价改价：登记到下一账期生效，不产生退款与补差
            subscription.schedulePlanChange(plan.code(), amount, price.id(), now);
        } else {
            throw new PlanChangeRejectedException(
                    "订阅状态不允许换套餐: " + subscription.status().name());
        }
        subscriptions.update(subscription);
        return toDetail(subscription);
    }

    @Override
    public SubscriptionDetail cancelPendingPlanChange(String subscriptionId, String scopeMerchantId) {
        Subscription subscription = requireSubscription(subscriptionId, scopeMerchantId);
        if (subscription.pendingPlanCode() == null) {
            throw new PlanChangeRejectedException("没有待生效的换套餐登记，无需撤销");
        }
        if (subscription.status() != SubscriptionStatus.ACTIVE) {
            throw new PlanChangeRejectedException(
                    "订阅状态不允许撤销换套餐: " + subscription.status().name());
        }
        subscription.cancelPendingPlanChange(clock.instant());
        subscriptions.update(subscription);
        return toDetail(subscription);
    }

    @Override
    public PlanChangeQuote quotePlanChange(String subscriptionId, String planId, String scopeMerchantId) {
        Subscription subscription = requireSubscription(subscriptionId, scopeMerchantId);
        if (planId == null || planId.isBlank()) {
            throw new IllegalArgumentException("目标套餐不能为空");
        }
        Plan plan = plans.findById(planId).orElseThrow(() -> new NoSuchElementException("套餐不存在: " + planId));
        PlanPrice price = requirePlanForChange(subscription, plan, scopeMerchantId);
        Money target = price.amount();
        Instant now = clock.instant();
        if (subscription.status() == SubscriptionStatus.ACTIVE && isUpgrade(subscription, target)) {
            Money delta = BillingProration.upgradeDelta(
                    subscription.amount(),
                    target,
                    subscription.currentPeriodStart(),
                    subscription.currentPeriodEnd(),
                    now);
            return new PlanChangeQuote(
                    EFFECTIVE_NOW,
                    subscription.amount().minorUnits(),
                    target.minorUnits(),
                    delta.minorUnits(),
                    target.currency().getCurrencyCode(),
                    now);
        }
        return new PlanChangeQuote(
                EFFECTIVE_NEXT_PERIOD,
                subscription.amount().minorUnits(),
                target.minorUnits(),
                0,
                target.currency().getCurrencyCode(),
                subscription.currentPeriodEnd());
    }

    /**
     * 换套餐前的统一校验：商户归属、同商户、套餐在售、有在售价目、币种一致、与当前套餐不等价（ADR 0051）。
     *
     * @return 目标套餐的在售价目
     */
    private PlanPrice requirePlanForChange(Subscription subscription, Plan plan, String scopeMerchantId) {
        // 套餐必须与订阅同商户：换到别家商户的套餐会让账务归属错位（ADR 0037/0051）
        String subscriptionMerchant =
                subscriptions.findMerchantId(subscription.id()).orElse(defaultMerchantId);
        BillingMerchantScope.requireOwned(
                plans.findMerchantId(plan.id()).orElse(defaultMerchantId), scopeMerchantId, "套餐", plan.id());
        if (!subscriptionMerchant.equals(plans.findMerchantId(plan.id()).orElse(defaultMerchantId))) {
            throw new PlanChangeRejectedException("目标套餐不属于订阅所在商户");
        }
        if (!plan.usableForNewSubscription()) {
            throw new PlanChangeRejectedException("套餐已归档，不能再用于换套餐: " + plan.code());
        }
        PlanPrice price = plans.findActivePrice(plan.id())
                .orElseThrow(() -> new PlanChangeRejectedException("套餐缺少在售价目: " + plan.code()));
        Money amount = price.amount();
        if (amount.currency() != subscription.amount().currency()) {
            throw new PlanChangeRejectedException(
                    "目标套餐币种与订阅不一致: " + amount.currency().getCurrencyCode());
        }
        if (plan.code().equals(subscription.planCode()) && amount.equals(subscription.amount())) {
            throw new PlanChangeRejectedException("目标套餐与当前套餐一致");
        }
        if (subscription.status() != SubscriptionStatus.TRIALING
                && subscription.status() != SubscriptionStatus.ACTIVE) {
            throw new PlanChangeRejectedException(
                    "订阅状态不允许换套餐: " + subscription.status().name());
        }
        return price;
    }

    private static boolean isUpgrade(Subscription subscription, Money target) {
        return target.minorUnits() > subscription.amount().minorUnits();
    }

    @Override
    public void voidInvoice(String invoiceId, VoidInvoiceCommand command, String scopeMerchantId) {
        Invoice invoice = requireInvoice(invoiceId, scopeMerchantId);
        String reason = normalizeVoidReason(command.reason());
        if (invoice.status() == InvoiceStatus.DRAFT || invoice.status() == InvoiceStatus.OPEN) {
            // 先让在途单落定再作废，否则渠道扣款成功会让资金与应收脱钩（ADR 0042）
            paymentOrders.findActiveByInvoiceId(invoiceId).ifPresent(active -> {
                throw new InvoiceVoidRejectedException(
                        invoiceId, active.id(), active.status().name());
            });
        }
        invoice.voidInvoice(reason, clock.instant());
        invoices.update(invoice);
    }

    private static String normalizeVoidReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("作废原因不能为空");
        }
        String text = reason.trim();
        if (text.length() > MAX_VOID_REASON_LENGTH) {
            throw new IllegalArgumentException("作废原因不能超过 " + MAX_VOID_REASON_LENGTH + " 字");
        }
        return text;
    }

    @Override
    public InvoiceDetail queryInvoice(String id, String scopeMerchantId) {
        return toDetail(requireInvoice(id, scopeMerchantId));
    }

    @Override
    public List<InvoiceDetail> listInvoices(String subscriptionId, int limit, String scopeMerchantId) {
        requireSubscription(subscriptionId, scopeMerchantId);
        return invoices.findBySubscriptionId(subscriptionId, clamp(limit)).stream()
                .map(SubscriptionApplicationServiceImpl::toDetail)
                .toList();
    }

    private Subscription requireSubscription(String id, String scopeMerchantId) {
        Subscription subscription =
                subscriptions.findById(id).orElseThrow(() -> new NoSuchElementException("订阅不存在: " + id));
        BillingMerchantScope.requireOwned(
                subscriptions.findMerchantId(id).orElse(defaultMerchantId), scopeMerchantId, "订阅", id);
        return subscription;
    }

    private Invoice requireInvoice(String id, String scopeMerchantId) {
        Invoice invoice = invoices.findById(id).orElseThrow(() -> new NoSuchElementException("账单不存在: " + id));
        String merchantId =
                subscriptions.findMerchantId(invoice.subscriptionId()).orElse(defaultMerchantId);
        BillingMerchantScope.requireOwned(merchantId, scopeMerchantId, "账单", id);
        return invoice;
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
                subscription.billingPeriod() == null
                        ? null
                        : subscription.billingPeriod().unit().name(),
                subscription.billingPeriod() == null
                        ? null
                        : subscription.billingPeriod().length(),
                subscription.periodAnchorDay(),
                subscription.pendingPlanCode(),
                subscription.pendingAmount() == null
                        ? null
                        : subscription.pendingAmount().minorUnits(),
                subscription.pendingPlanCode() == null ? null : subscription.currentPeriodEnd(),
                subscription.isCancelAtPeriodEnd(),
                subscription.createdAt(),
                subscription.updatedAt());
    }

    private static InvoiceDetail toDetail(Invoice invoice) {
        return new InvoiceDetail(
                invoice.id(),
                invoice.subscriptionId(),
                invoice.kind().name(),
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
