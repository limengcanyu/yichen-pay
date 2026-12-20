package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceStatus;
import io.github.rock.yichen.pay.core.billing.PaymentMethod;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.billing.SubscriptionStatus;
import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import io.github.rock.yichen.pay.core.payment.PaymentStatus;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import io.github.rock.yichen.pay.core.port.PaymentMethodRepository;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.NoSuchElementException;
import org.springframework.stereotype.Service;

/**
 * 手动重扣：控制台对一条失败的扣款尝试再扣一次。
 * <p>
 * 只允许失败尝试重扣，且账单仍需待支付、订阅未取消、有有效支付方式；扣款复用
 * {@link PaymentApplicationService#chargeInvoice}，幂等键用 {@code PAY-<账单号>-M<n>}
 * 与自动阶梯的 {@code A<n>} 区分。手动重扣不重置阶梯，失败后自动任务的尝试序号自然 +1。
 */
@Service
public class ChargeAttemptRetryService {

    private final PaymentOrderRepository paymentOrders;
    private final InvoiceRepository invoices;
    private final SubscriptionRepository subscriptions;
    private final PaymentMethodRepository paymentMethods;
    private final PaymentApplicationService payments;
    private final Counter manualRetryCounter;

    public ChargeAttemptRetryService(
            PaymentOrderRepository paymentOrders,
            InvoiceRepository invoices,
            SubscriptionRepository subscriptions,
            PaymentMethodRepository paymentMethods,
            PaymentApplicationService payments,
            MeterRegistry registry) {
        this.paymentOrders = paymentOrders;
        this.invoices = invoices;
        this.subscriptions = subscriptions;
        this.paymentMethods = paymentMethods;
        this.payments = payments;
        this.manualRetryCounter = Counter.builder("yichen.billing.charge.manual_retry")
                .description("控制台手动重扣次数")
                .register(registry);
    }

    /**
     * 对失败的扣款尝试立即再扣一次。
     *
     * @return 新（或复用的在途）支付单号与落库后的状态
     * @throws NoSuchElementException      支付单或账单不存在、支付单未关联账单
     * @throws ChargeNotRetryableException 尝试不可重扣
     * @throws InvoiceNotPayableException  账单已不是待支付
     */
    public RetryResult retry(String paymentOrderId) {
        PaymentOrder order = paymentOrders
                .findById(paymentOrderId)
                .orElseThrow(() -> new NoSuchElementException("支付单不存在: " + paymentOrderId));
        String invoiceId = paymentOrders
                .findInvoiceId(paymentOrderId)
                .orElseThrow(() -> new NoSuchElementException("支付单未关联账单: " + paymentOrderId));
        if (order.status() != PaymentStatus.FAILED) {
            throw new ChargeNotRetryableException("只有失败的扣款尝试可以重扣: " + paymentOrderId + " (" + order.status() + ")");
        }

        Invoice invoice =
                invoices.findById(invoiceId).orElseThrow(() -> new NoSuchElementException("账单不存在: " + invoiceId));
        if (invoice.status() != InvoiceStatus.OPEN) {
            throw new InvoiceNotPayableException(invoice.id(), invoice.status().name());
        }
        Subscription subscription = subscriptions
                .findById(invoice.subscriptionId())
                .orElseThrow(() -> new NoSuchElementException("订阅不存在: " + invoice.subscriptionId()));
        if (subscription.status() == SubscriptionStatus.CANCELED) {
            throw new ChargeNotRetryableException("订阅已取消，不能重扣: " + subscription.id());
        }
        if (subscription.status() == SubscriptionStatus.PAUSED) {
            // 暂停冻结扣款，人工重扣也不能绕过（ADR 0058）
            throw new ChargeNotRetryableException("订阅已暂停，恢复后才能重扣: " + subscription.id());
        }
        PaymentMethod method = paymentMethods
                .findActiveBySubscriptionId(subscription.id())
                .orElseThrow(() -> new ChargeNotRetryableException("订阅没有有效支付方式，请先绑定: " + subscription.id()));

        int failedAttempts = paymentOrders
                .chargeFailureStats(invoice.id())
                .map(PaymentOrderRepository.ChargeFailureStats::failedAttempts)
                .orElse(0);
        String orderNo = payments.chargeInvoice(new PaymentApplicationService.ChargeCommand(
                invoice.id(),
                invoice.id(),
                method.provider(),
                method.token(),
                invoice.amount(),
                "PAY-" + invoice.id() + "-M" + (failedAttempts + 1),
                method.id()));
        manualRetryCounter.increment();
        return new RetryResult(orderNo, payments.queryPayment(orderNo).status());
    }

    /** 手动重扣结果。 */
    public record RetryResult(String paymentOrderId, String status) {}
}
