package io.github.rock.yichen.pay.app.billing;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.PaymentApplicationService.CreatePaymentCommand;
import io.github.rock.yichen.pay.core.billing.Invoice;
import io.github.rock.yichen.pay.core.billing.InvoiceStatus;
import io.github.rock.yichen.pay.core.payment.PaymentOrder;
import io.github.rock.yichen.pay.core.port.InvoiceRepository;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import java.time.Clock;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 账单收款：把 {@code OPEN} 账单变成支付单。
 * <p>
 * 同一账单最多一张在途单（{@code CREATED} / {@code PAYING}），重复调用直接返回该单号；
 * 支付失败后可以重新发起，幂等键带随机后缀，不占用账单的幂等语义。
 */
@Service
public class InvoicePaymentService {

    private final InvoiceRepository invoices;
    private final PaymentOrderRepository paymentOrders;
    private final SubscriptionRepository subscriptions;
    private final PaymentApplicationService payments;
    private final Clock clock;

    public InvoicePaymentService(
            InvoiceRepository invoices,
            PaymentOrderRepository paymentOrders,
            SubscriptionRepository subscriptions,
            PaymentApplicationService payments,
            Clock clock) {
        this.invoices = invoices;
        this.paymentOrders = paymentOrders;
        this.subscriptions = subscriptions;
        this.payments = payments;
        this.clock = clock;
    }

    /**
     * 为账单创建支付单。
     *
     * @return 支付单号；账单已有在途单时返回既有单号
     * @throws NoSuchElementException    账单不存在
     * @throws InvoiceNotPayableException 账单不在 {@code OPEN} 状态
     */
    public String createPayment(String invoiceId) {
        return createPayment(invoiceId, null);
    }

    /**
     * 为账单创建支付单，{@code scopeMerchantId} 非空时账单必须属于该商户（ADR 0038）。
     *
     * @param scopeMerchantId 调用方被限制的商户，null 表示不限制
     */
    public String createPayment(String invoiceId, String scopeMerchantId) {
        Invoice invoice =
                invoices.findById(invoiceId).orElseThrow(() -> new NoSuchElementException("账单不存在: " + invoiceId));
        BillingMerchantScope.requireOwned(
                subscriptions.findMerchantId(invoice.subscriptionId()).orElse(null), scopeMerchantId, "账单", invoiceId);
        if (invoice.status() != InvoiceStatus.OPEN) {
            throw new InvoiceNotPayableException(invoice.id(), invoice.status().name());
        }

        Optional<PaymentOrder> active = paymentOrders.findActiveByInvoiceId(invoiceId);
        if (active.isPresent()) {
            return active.get().id();
        }

        CreatePaymentCommand command = new CreatePaymentCommand(
                null,
                invoice.id(),
                invoice.amount(),
                "订阅账单 " + invoice.id(),
                "PAY-" + invoice.id() + "-" + UUID.randomUUID());
        try {
            return payments.createPayment(command, invoice.id());
        } catch (DuplicateKeyException ex) {
            // 并发请求刚建了在途单：部分唯一索引兜底，返回已经存在的那张
            return paymentOrders
                    .findActiveByInvoiceId(invoiceId)
                    .map(PaymentOrder::id)
                    .orElseThrow(() -> ex);
        }
    }
}
